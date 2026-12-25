#!/usr/bin/env python3
"""Prueba tools/turno.py en carpetas temporales, todo a la vez (~20 s): python tools/test-turno.py"""
import json, os, signal, subprocess, sys, tempfile, time
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

GUION = Path(os.environ.get("TURNO_PY") or Path(__file__).with_name("turno.py"))


class Banco:
    """Una cola propia, para que cada prueba vaya por su lado."""

    def __init__(self):
        self.base = Path(tempfile.mkdtemp(prefix="turno-"))
        self.reg, self.candado = self.base / "reg", self.base / "MIDIENDO.lock"
        self.entorno = {k: v for k, v in os.environ.items() if k != "OTO_TURNO"} | {"OTO_TURNO_DIR": str(self.base)}

    def turno(self, *a):
        return subprocess.Popen([sys.executable, str(GUION), *a], env=self.entorno, stdout=subprocess.PIPE,
                                stderr=subprocess.PIPE, text=True, encoding="utf-8")

    def python(self, modo, quien, codigo, prioridad="normal"):
        return self.turno(modo, "--quien", quien, "--prioridad", prioridad, "--", sys.executable, "-c", codigo)

    def tarea(self, modo, quien, segundos=0.3, prioridad="normal"):
        """Vuelve cuando ya está en la cola, para fijar el orden de llegada."""
        p = self.python(modo, quien, self.apunta(quien, segundos), prioridad)
        self.hasta(lambda: f"{quien} (" in self.estado() or f"+ {quien}" in self.registro(), f"{quien} no llega a la cola")
        return p

    def suelto(self, modo, quien, codigo, *opciones):
        """Lo lanza una sesión de mentira, que sigue viva: devuelve la sesión y el nombre del trabajo."""
        orden = [sys.executable, str(GUION), modo, "--quien", quien, *opciones, "--suelto", "--", sys.executable, "-c", codigo]
        sesion = subprocess.Popen([sys.executable, "-c", f"import subprocess,time;print(subprocess.run({orden!r},capture_output=True,text=True,encoding='utf-8').stdout.split(':')[0],flush=True);time.sleep(99)"],
                                  env=self.entorno, stdout=subprocess.PIPE, text=True, start_new_session=True)
        return sesion, sesion.stdout.readline().strip()

    def resultado(self, cual, *opciones):
        p = self.turno("resultado", cual, *opciones)
        return p.communicate()[0], p.returncode

    def apunta(self, quien, segundos=0.3, codigo=0):
        """Una orden que apunta cuándo entra y sale. Con segundos=None ocupa el turno hasta [paso]: así el orden no
        depende de lo cargado que esté el PC."""
        espera = f"time.sleep({segundos})" if segundos is not None else \
            f"[time.sleep(.1) for _ in iter(lambda:os.path.exists(r'{self.base / 'paso'}'),True)]"
        return (f"import os,time;f=lambda x:open(r'{self.reg}','a').write(x+' {quien}\\n');"
                f"f('+');print('hola {quien}');{espera};f('-');raise SystemExit({codigo})")

    def estado(self):
        return self.turno("estado").communicate()[0].strip()

    def hasta(self, cond, mensaje, s=30):
        fin = time.time() + s
        while not cond():
            assert time.time() < fin, f"{mensaje}\n{self.estado()}"
            time.sleep(0.1)

    def registro(self):
        return self.reg.read_text().split("\n")[:-1] if self.reg.exists() else []

    def paso(self):
        (self.base / "paso").touch()

    def acaban(self, *ps):
        self.paso()
        assert [p.wait(90) for p in ps] == [0] * len(ps)
        assert self.estado() == "libre" and not self.candado.exists()


def por_orden_y_medir_a_solas(b):
    b.acaban(b.tarea("compilar", "a", None), b.tarea("medir", "b"), b.tarea("abrir", "c"), b.tarea("compilar", "d"))
    r = b.registro()
    assert r[:4] == ["+ a", "- a", "+ b", "- b"] and len(r) == 8, r


def abrir_convive_con_compilar(b):
    a, abrir, c = b.tarea("compilar", "a", None), b.tarea("abrir", "b"), b.tarea("compilar", "c")
    b.hasta(lambda: "- b" in b.registro(), "abrir no entra con la compilación en marcha")
    b.acaban(a, abrir, c)
    assert b.registro() == ["+ a", "+ b", "- b", "- a", "+ c", "- c"], b.registro()


def respeta_el_candado_de_un_script_suelto(b):
    b.candado.mkdir()
    p = b.tarea("medir", "a")
    time.sleep(3)
    assert b.candado.exists() and not b.reg.exists() and "vacío" in b.estado()
    b.candado.rmdir()
    b.acaban(p)


def el_turno_dura_lo_que_dure_la_orden(b):
    p = b.tarea("medir", "a", 60)
    b.hasta(b.reg.exists, "a no empieza")
    procesos = json.loads((b.base / "turno/cola.json").read_text("utf-8"))[0]["procesos"]
    p.kill(), p.wait()
    assert "vivo" in b.estado() and b.candado.exists()
    for pid in map(int, procesos):
        if pid != p.pid:
            os.kill(pid, 9)
    b.hasta(lambda: b.estado() == "libre", "no se libera el de un muerto")
    assert not b.candado.exists()


def quien_muere_esperando_recupera_su_puesto(b):
    a = b.tarea("compilar", "a", None)
    muerto, c = b.tarea("compilar", "b"), b.tarea("compilar", "c")
    muerto.kill(), muerto.wait()
    b.hasta(lambda: "b (" not in b.estado(), "b sigue en la cola")
    b.acaban(a, b.tarea("compilar", "b"), c)
    assert b.registro() == ["+ a", "- a", "+ b", "- b", "+ c", "- c"], b.registro()


def la_prioridad_adelanta_en_la_cola(b):
    b.acaban(b.tarea("compilar", "a", None, "baja"), b.tarea("compilar", "b", prioridad="baja"), b.tarea("compilar", "c"),
             b.tarea("compilar", "d", prioridad="alta"))
    assert b.registro() == ["+ a", "- a", "+ d", "- d", "+ c", "- c", "+ b", "- b"], b.registro()


def nadie_espera_para_siempre(b):
    a, alta = b.tarea("compilar", "a", None), b.tarea("compilar", "alta", prioridad="alta")
    # Uno normal que llegó hace 40 minutos ya no se deja adelantar.
    viejo = {"quien": "viejo", "modo": "compilar", "llegada": time.time() - 40 * 60}
    (b.base / "turno/perdidos.json").write_text(json.dumps([viejo]), "utf-8")
    b.acaban(a, b.tarea("compilar", "viejo"), alta)
    assert b.registro() == ["+ a", "- a", "+ viejo", "- viejo", "+ alta", "- alta"], b.registro()


def convive_con_puestos_sin_prioridad(b):
    a, c = b.tarea("compilar", "a", None), b.tarea("compilar", "c")
    cola = b.base / "turno/cola.json"
    cola.write_text(json.dumps([{k: v for k, v in e.items() if k != "prioridad"} for e in json.loads(cola.read_text("utf-8"))]), "utf-8")
    b.acaban(a, b.tarea("compilar", "alta", prioridad="alta"), c)
    assert b.registro() == ["+ a", "- a", "+ alta", "- alta", "+ c", "- c"], b.registro()


def matar_sesion(p):
    """Con todo su árbol, como hace la sesión al parar una orden."""
    if os.name == "nt":
        subprocess.run(["taskkill", "/T", "/F", "/PID", str(p.pid)], capture_output=True)
    else:
        os.killpg(p.pid, signal.SIGKILL)
    p.wait()


def suelto_acaba_aunque_muera_la_sesion_mientras_espera(b):
    a = b.tarea("compilar", "a", None)
    sesion, trabajo = b.suelto("compilar", "s", b.apunta("s", codigo=7))
    matar_sesion(sesion)
    assert b.resultado(trabajo)[1] == 75 and "+ s" not in b.registro()
    # Una espera del resultado cortada a medias no cambia nada.
    corta = b.turno("resultado", trabajo, "--esperar")
    corta.kill(), corta.wait()
    b.paso()
    texto, codigo = b.resultado("s", "--esperar")
    assert codigo == 7 and "hola s" in texto and "código 7" in texto, texto
    b.acaban(a)
    assert b.registro() == ["+ a", "- a", "+ s", "- s"], b.registro()


def suelto_acaba_aunque_muera_la_sesion_mientras_ejecuta(b):
    sesion, trabajo = b.suelto("medir", "s", b.apunta("s", 4))
    b.hasta(lambda: b.reg.exists(), "s no empieza")
    matar_sesion(sesion)
    assert "s (medir, desde" in b.estado()
    assert b.resultado(trabajo, "--esperar")[1] == 0
    b.acaban()
    assert b.registro() == ["+ s", "- s"], b.registro()


def dos_sueltos_no_se_pisan_y_respetan_la_prioridad(b):
    a = b.tarea("compilar", "a", None)
    with ThreadPoolExecutor(3) as h:
        for f in [h.submit(b.suelto, "compilar", q, b.apunta(q), "--prioridad", pr) for q, pr in (("n", "normal"), ("baja", "baja"), ("alta", "alta"))]:
            matar_sesion(f.result()[0])
    b.paso()
    for q in ("n", "baja", "alta"):
        texto, codigo = b.resultado(q, "--esperar")
        assert codigo == 0 and f"hola {q}" in texto and texto.count("hola") == 1, texto
    b.acaban(a)
    assert b.registro() == [x for q in ("a", "alta", "n", "baja") for x in (f"+ {q}", f"- {q}")], b.registro()


def relanzar_suelto_conserva_el_puesto(b):
    a = b.tarea("compilar", "a", None)
    viejo, c = b.tarea("compilar", "b"), b.tarea("compilar", "c")
    viejo.kill(), viejo.wait()
    sesion, _ = b.suelto("compilar", "b", b.apunta("b"))
    matar_sesion(sesion)
    b.paso()
    assert b.resultado("b", "--esperar")[1] == 0
    b.acaban(a, c)
    assert b.registro() == ["+ a", "- a", "+ b", "- b", "+ c", "- c"], b.registro()


def el_que_caduca_en_la_cola_guarda_su_puesto(b):
    a = b.tarea("compilar", "a", None)
    corto = b.turno("compilar", "--quien", "b", "--espera", "0.01", "--", sys.executable, "-c", "")
    b.hasta(lambda: "b (" in b.estado(), "b no llega")
    c = b.tarea("compilar", "c")
    assert corto.wait(20) == 1
    b.acaban(a, b.tarea("compilar", "b"), c)
    assert b.registro() == ["+ a", "- a", "+ b", "- b", "+ c", "- c"], b.registro()


def el_tope_para_su_arbol_y_nada_mas(b):
    latido = "import time\nwhile 1: open(r'{}','a').write('x'); time.sleep(.1)"
    ajeno, nieto = b.base / "ajeno", b.base / "nieto"
    fuera = subprocess.Popen([sys.executable, "-c", latido.format(ajeno)])
    try:
        codigo = f"import subprocess,sys,time;subprocess.Popen([sys.executable,'-c',{latido.format(nieto)!r}]);time.sleep(60)"
        assert b.turno("medir", "--quien", "a", "--tope", "0.05", "--", sys.executable, "-c", codigo).wait(30) == 124
        assert b.estado() == "libre"
        antes = nieto.stat().st_size, ajeno.stat().st_size
        time.sleep(1)
        assert antes[0] > 0 and nieto.stat().st_size == antes[0], "el nieto sigue vivo"
        assert ajeno.stat().st_size > antes[1] and fuera.poll() is None, "ha parado algo ajeno"
        sesion, trabajo = b.suelto("medir", "s", "import time;time.sleep(60)", "--tope", "0.03")
        matar_sesion(sesion)
        texto, final = b.resultado(trabajo, "--esperar")
        assert final == 124 and "tope" in texto, texto
    finally:
        fuera.kill()


def a_mano_se_suelta_o_caduca(b):
    b.turno("coger", "medir", "--quien", "a", "--max", "5").wait(30)
    assert "caduca" in b.estado()
    b.turno("soltar", "--quien", "a").wait(30)
    assert b.estado() == "libre"
    b.turno("coger", "medir", "--quien", "a", "--max", "0.03").wait(30)
    b.hasta(lambda: b.estado() == "libre", "no caduca")
    assert not b.candado.exists()


def dentro_de_un_turno_no_espera_y_devuelve_el_codigo(b):
    dentro = [sys.executable, str(GUION), "medir", "--quien", "x", "--", sys.executable, "-c", "raise SystemExit(7)"]
    assert b.turno("compilar", "--quien", "a", "--", *dentro).wait(30) == 7
    assert b.turno("compilar", "--quien", "a", "--", "no-existe-esta-orden").wait(30) == 1
    assert b.estado() == "libre"


def varios_a_la_vez_nunca_dos_dentro(b):
    codigo = f"import time;f=lambda x:open(r'{b.reg}','a').write(x+'\\n');f('+');time.sleep(.2);f('-')"
    b.acaban(*[b.python("compilar", f"n{i}", codigo) for i in range(5)])
    assert b.registro() == ["+", "-"] * 5, b.registro()


def lanzar_suelto_win32_popen_y_fallback_wmi(b):
    import importlib.util
    from unittest import mock

    spec = importlib.util.spec_from_file_location("turno_mod", GUION)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    orden, entorno = [sys.executable, "-c", "pass"], {"OTO_TURNO_DIR": str(b.base)}
    esperado = (
        getattr(subprocess, "CREATE_NEW_PROCESS_GROUP", 0x00000200)
        | getattr(subprocess, "DETACHED_PROCESS", 0x00000008)
        | getattr(subprocess, "CREATE_NO_WINDOW", 0x08000000)
        | getattr(subprocess, "CREATE_BREAKAWAY_FROM_JOB", 0x01000000)
    )
    with mock.patch.object(mod, "WINDOWS", True), \
            mock.patch.object(mod.subprocess, "CREATE_NEW_PROCESS_GROUP", 0x00000200, create=True), \
            mock.patch.object(mod.subprocess, "DETACHED_PROCESS", 0x00000008, create=True), \
            mock.patch.object(mod.subprocess, "CREATE_NO_WINDOW", 0x08000000, create=True), \
            mock.patch.object(mod.subprocess, "CREATE_BREAKAWAY_FROM_JOB", 0x01000000, create=True), \
            mock.patch.object(mod.subprocess, "Popen") as popen, \
            mock.patch.object(mod, "_lanzar_suelto_wmi") as wmi:
        mod.lanzar_suelto(orden, entorno)
        popen.assert_called_once_with(
            orden,
            env=entorno,
            stdin=subprocess.DEVNULL,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            close_fds=True,
            creationflags=esperado,
        )
        wmi.assert_not_called()

        popen.reset_mock()
        popen.side_effect = OSError(5, "Access is denied")
        mod.lanzar_suelto(orden, entorno)
        popen.assert_called_once()
        wmi.assert_called_once_with(orden, entorno)


def resultado_busca_exacto_y_prefiere_lanzado_sin_leer_todos(b):
    trabajos = b.base / "turno" / "trabajos"
    # Trabajo histórico corrupto: si resultado() escanease todo en O(N), fallaría al parsearlo.
    roto = trabajos / "otro-01-000000-1"
    roto.mkdir(parents=True)
    (roto / "ficha.json").write_text("{json invalido", "utf-8")

    def crear(nombre, quien, texto, codigo, lanzado, mtime=None):
        t = trabajos / nombre
        t.mkdir(parents=True)
        ahora = time.time()
        ficha = {"id": nombre, "quien": quien, "lanzado": lanzado, "empezo": lanzado, "fin": ahora,
                 "codigo": codigo, "proceso": None}
        (t / "ficha.json").write_text(json.dumps(ficha), "utf-8")
        (t / "salida.log").write_text(texto + "\n", "utf-8")
        mt = lanzado if mtime is None else mtime
        os.utime(t / "ficha.json", (mt, mt))

    ahora = time.time()
    # El trabajo anterior acaba más tarde (mtime más reciente), pero debe elegirse el de lanzado mayor.
    crear("a_b-01-000001-1", "a/b", "viejo", 1, ahora - 20, mtime=ahora - 5)
    crear("a_b-01-000002-2", "a/b", "nuevo", 0, ahora - 10, mtime=ahora - 10)

    texto, codigo = b.resultado("a_b-01-000001-1")
    assert codigo == 1 and "viejo" in texto, (codigo, texto)

    texto, codigo = b.resultado("a/b")
    assert codigo == 0 and "nuevo" in texto, (codigo, texto)


def polling_backoff_y_lectura_unica(b):
    import argparse, importlib.util

    spec = importlib.util.spec_from_file_location("turno_mod", GUION)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)

    turno = mod.Turno(b.base)
    pausas = []
    real_sleep = mod.time.sleep

    def fake_sleep(s):
        pausas.append(s)
        if len(pausas) == 5 and b.candado.exists():
            b.candado.rmdir()

    b.candado.mkdir()
    mod.time.sleep = fake_sleep
    try:
        yo = turno.esperar("medir", "bk", 1, "normal")
        turno.quitar(yo["id"])
    finally:
        mod.time.sleep = real_sleep
    assert pausas == [0.2, 0.5, 1.0, 2.0, 2.0], pausas

    # resultado --esperar debe usar backoff y leer ficha.json una sola vez por vuelta.
    t = b.base / "turno" / "trabajos" / "bk-01-000001-1"
    t.mkdir(parents=True)
    ahora = time.time()
    ficha = {"id": t.name, "quien": "bk", "lanzado": ahora, "empezo": ahora, "fin": None,
             "codigo": None, "proceso": [os.getpid(), mod.nacido(os.getpid())]}
    (t / "ficha.json").write_text(json.dumps(ficha), "utf-8")

    pausas.clear()
    lecturas = 0
    real_leer = mod.leer_ficha

    def fake_leer(carpeta):
        nonlocal lecturas
        lecturas += 1
        datos = real_leer(carpeta)
        if lecturas >= 6:
            datos["fin"] = time.time()
            datos["codigo"] = 0
        return datos

    mod.time.sleep = lambda s: pausas.append(s)
    mod.leer_ficha = fake_leer
    try:
        rc = mod.resultado(turno, argparse.Namespace(cual=t.name, esperar=True, lineas=20))
    finally:
        mod.time.sleep = real_sleep
        mod.leer_ficha = real_leer
    assert rc == 0 and pausas == [0.2, 0.5, 1.0, 2.0, 2.0], (rc, pausas)
    assert lecturas == 6, lecturas


def estado_no_reescribe_cola_sin_cambios(b):
    a = b.tarea("compilar", "a", None)
    cola = b.base / "turno/cola.json"
    antes = time.time() - 60
    os.utime(cola, (antes, antes))
    mtime_antes = cola.stat().st_mtime_ns
    assert "a (compilar" in b.estado()
    assert "a (compilar" in b.estado()
    assert cola.stat().st_mtime_ns == mtime_antes, "cola.json se reescribió sin cambios"
    b.acaban(a)


def poda_trabajos_viejos_y_conserva_recientes(b):
    raiz = b.base / "turno/trabajos"
    raiz.mkdir(parents=True, exist_ok=True)
    hace_10d = time.time() - 10 * 24 * 3600
    for i in range(55):
        t = raiz / f"viejo-{i:02d}"
        t.mkdir()
        (t / "ficha.json").write_text(json.dumps({"id": t.name, "quien": "x", "lanzado": hace_10d + i, "fin": hace_10d + i, "codigo": 0}), "utf-8")
    pendiente = raiz / "pendiente-viejo"
    pendiente.mkdir()
    (pendiente / "ficha.json").write_text(json.dumps({"id": pendiente.name, "quien": "x", "lanzado": hace_10d, "fin": None, "codigo": None}), "utf-8")
    sesion, trabajo = b.suelto("compilar", "poda", b.apunta("poda", 0.1))
    matar_sesion(sesion)
    assert b.resultado(trabajo, "--esperar")[1] == 0
    restantes = {p.name for p in raiz.iterdir() if p.is_dir()}
    for i in range(5):
        assert f"viejo-{i:02d}" not in restantes, f"viejo-{i:02d} debía haberse podado"
    for i in range(5, 55):
        assert f"viejo-{i:02d}" in restantes, f"viejo-{i:02d} debía conservarse (últimos 50)"
    assert "pendiente-viejo" in restantes, "un trabajo sin fin no debe podarse"
    assert trabajo in restantes
    b.acaban()


pruebas = [f for n, f in list(globals().items()) if callable(f) and n not in ("Banco", "ThreadPoolExecutor", "Path", "matar_sesion")]
with ThreadPoolExecutor(len(pruebas)) as hilos:
    fallos = 0
    for f, r in [(f, hilos.submit(f, Banco())) for f in pruebas]:
        error = r.exception()
        fallos += error is not None
        print("mal " if error else "bien", f.__name__, repr(error) if error else "")
sys.exit(fallos > 0)
