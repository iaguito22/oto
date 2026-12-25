#!/usr/bin/env python3
"""Turno del PC: que compilar, medir y abrir Oto no se pisen entre agentes. Por prioridad y orden de llegada.

  python tools/turno.py estado
  python tools/turno.py compilar --quien letras -- <orden...>   espera, ejecuta y suelta (también si se mata)
  python tools/turno.py compilar --quien letras --suelto -- <orden...>   lo mismo sin depender de la sesión que lo lanza
  python tools/turno.py resultado letras --esperar              su salida y su código; se puede cortar y repetir
  python tools/turno.py coger medir --quien letras --max 20     para varias órdenes seguidas; caduca a los 20 min
  python tools/turno.py soltar --quien letras

medir: el PC para uno solo. compilar: de uno en uno (la memoria no da para dos), pero se puede abrir Oto.
abrir: Oto para mirar algo sin medir; solo espera a quien mide.

--prioridad alta (cortes de música y tirones), normal (lo demás) o baja (medir herramientas). No cuela sin límite: alta
adelanta a lo normal que llegó hace menos de 30 min y a lo bajo de hace menos de 90. A quien ya tiene el turno, nunca.

--suelto sigue aunque la sesión se pare o se quede sin cuota. Guarda registro en scratchpad/turno/trabajos/. --tope: minutos
máximos ejecutando (60); al pasarse se para lo que lanzó esa orden, y nada más.

El turno de un proceso muerto se libera solo; uno cogido a mano no tiene proceso y caduca. Quien muere o caduca esperando
recupera su puesto si vuelve con el mismo --quien y modo en menos de 24 horas.

Un solo turno para todas las copias del repo: vive en el scratchpad/ del checkout principal (o en OTO_TURNO_DIR).
Mientras alguien lo tiene existe MIDIENDO.lock, el candado de los scripts sueltos: también los respeta.
"""
import argparse, json, os, re, shutil, signal, subprocess, sys, time
from contextlib import contextmanager
from pathlib import Path

MODOS = ("medir", "compilar", "abrir")
JUNTOS = {("abrir", "abrir"), ("abrir", "compilar"), ("compilar", "abrir")}
FIRMA = "turno.py"
GUARDA_PUESTO_S = 24 * 3600
ESPERA_MIN, TOPE_MIN = 12 * 60, 60
PENDIENTE, PERDIDO, PASADO_DE_TOPE = 75, 76, 124  # códigos de salida propios
# Segundos que se suman a la hora de llegada para ordenar la cola.
PRIORIDADES = {"alta": 0, "normal": 30 * 60, "baja": 90 * 60}
POLL_BACKOFF = (0.2, 0.5, 1.0, 2.0)
TRABAJOS_MAX_EDAD_S = 7 * 24 * 3600
TRABAJOS_CONSERVAR = 50
WINDOWS = os.name == "nt"

if WINDOWS:
    import ctypes
    from ctypes import wintypes

    _KERNEL32 = ctypes.WinDLL("kernel32", use_last_error=True)
    _KERNEL32.OpenProcess.argtypes = (wintypes.DWORD, wintypes.BOOL, wintypes.DWORD)
    _KERNEL32.OpenProcess.restype = wintypes.HANDLE
    _KERNEL32.GetProcessTimes.argtypes = (
        wintypes.HANDLE,
        ctypes.POINTER(wintypes.FILETIME),
        ctypes.POINTER(wintypes.FILETIME),
        ctypes.POINTER(wintypes.FILETIME),
        ctypes.POINTER(wintypes.FILETIME),
    )
    _KERNEL32.GetProcessTimes.restype = wintypes.BOOL
    _KERNEL32.CloseHandle.argtypes = (wintypes.HANDLE,)
    _KERNEL32.CloseHandle.restype = wintypes.BOOL
    _KERNEL32.CreateJobObjectW.restype = wintypes.HANDLE
    _NTDLL = ctypes.WinDLL("ntdll")
    _FILETIME = wintypes.FILETIME
    _HANDLE = wintypes.HANDLE
    _BYREF = ctypes.byref


def _raiz_git(repo):
    for base in (repo, *repo.parents):
        git_dir = base / ".git"
        if git_dir.is_dir():
            return base
        if git_dir.is_file():
            break
    git = subprocess.run(["git", "-C", str(repo), "rev-parse", "--path-format=absolute", "--git-common-dir"],
                         capture_output=True, text=True)
    return Path(git.stdout.strip()).parent if git.returncode == 0 else repo


def carpeta():
    if os.environ.get("OTO_TURNO_DIR"):
        return Path(os.environ["OTO_TURNO_DIR"])
    repo = Path(__file__).resolve().parent.parent
    if (repo.parent / "oto" / "AGENTS.md").is_file():  # copias y worktrees junto al principal
        return repo.parent / "oto" / "scratchpad"
    return _raiz_git(repo) / "scratchpad"


def nacido(pid):
    """Cuándo arrancó el proceso (los pid se reutilizan), o None si ya no existe."""
    if not WINDOWS:
        try:
            campos = Path(f"/proc/{pid}/stat").read_text().rsplit(")", 1)[1].split()
            return None if campos[0] == "Z" else campos[19]
        except OSError:
            return None
    h = _HANDLE(_KERNEL32.OpenProcess(0x1000, False, pid))  # PROCESS_QUERY_LIMITED_INFORMATION
    if not h:
        return None
    try:
        t = [_FILETIME() for _ in range(4)]
        if not _KERNEL32.GetProcessTimes(h, *map(_BYREF, t)) or t[1].dwHighDateTime:  # t[1]: hora de salida
            return None
        return str(t[0].dwHighDateTime << 32 | t[0].dwLowDateTime)
    finally:
        _KERNEL32.CloseHandle(h)


class Turno:
    def __init__(self, base):
        self.dir, self.viejo = base / "turno", base / "MIDIENDO.lock"
        self.dir.mkdir(parents=True, exist_ok=True)

    @contextmanager
    def cola(self):
        """La lista, por orden de llegada y sin muertos ni caducados. Cerrojo del sistema: se suelta si el proceso muere."""
        with open(self.dir / "cerrojo", "a+b") as f:
            if WINDOWS:
                import msvcrt
                f.seek(0)
                while True:
                    try:
                        msvcrt.locking(f.fileno(), msvcrt.LK_NBLCK, 1)
                        break
                    except OSError:
                        time.sleep(0.05)
            else:
                import fcntl
                fcntl.flock(f, fcntl.LOCK_EX)
            datos = self.dir / "cola.json"
            try:
                raw_antes = datos.read_text("utf-8")
                antes = json.loads(raw_antes)
            except (OSError, ValueError):
                raw_antes = None
                antes = []
            antes_json = json.dumps(antes, ensure_ascii=False, indent=1)
            lista = [e for e in antes if self.vivo(e)]
            for e in antes:
                if e not in lista:
                    if not e["desde"]:
                        self.guardar_puesto(e)
                    print(f"[turno] libero el de {e['quien']} ({e['modo']}): " + ("caducó" if e["hasta"] else "su proceso ya no existe"), file=sys.stderr)
            try:
                yield lista
            finally:
                if not any(e["desde"] for e in lista) and self.es_mio():
                    self.borrar_candado()
                despues_json = json.dumps(lista, ensure_ascii=False, indent=1)
                if despues_json != antes_json or (raw_antes is None and lista):
                    tmp = datos.with_suffix(".tmp")
                    tmp.write_text(despues_json, "utf-8")
                    os.replace(tmp, datos)
                if WINDOWS:
                    f.seek(0)
                    msvcrt.locking(f.fileno(), msvcrt.LK_UNLCK, 1)

    def perdidos(self):
        try:
            lista = json.loads((self.dir / "perdidos.json").read_text("utf-8"))
        except (OSError, ValueError):
            return []
        return [e for e in lista if time.time() - e["llegada"] < GUARDA_PUESTO_S]

    def guardar_puesto(self, e):
        (self.dir / "perdidos.json").write_text(json.dumps([*self.perdidos(), e], ensure_ascii=False), "utf-8")

    def recuperar_puesto(self, lista, yo):
        """Entra según su prioridad y su llegada (la de antes, si murió esperando lo mismo), detrás de quien tiene el turno."""
        perdidos = self.perdidos()
        mio = next((e for e in perdidos if (e["quien"], e["modo"]) == (yo["quien"], yo["modo"])), None)
        if mio:
            yo["llegada"] = mio["llegada"]
            (self.dir / "perdidos.json").write_text(json.dumps([e for e in perdidos if e is not mio], ensure_ascii=False), "utf-8")
            print(f"[turno] {yo['quien']}: recuperas tu puesto de las {hora(mio['llegada'])}", file=sys.stderr, flush=True)
        sitio = next((i for i, e in enumerate(lista) if not e["desde"] and orden(e) > orden(yo)), len(lista))
        lista.insert(sitio, yo)

    @staticmethod
    def vivo(e):
        if e["hasta"]:
            return time.time() < e["hasta"]
        return any(nacido(int(p)) == n for p, n in e["procesos"].items())

    def es_mio(self):
        try:
            return (self.viejo / "quien").read_text("utf-8", "replace").startswith(FIRMA)
        except OSError:
            return False

    def poner_candado(self, yo):
        # Se crea entero y se renombra: nunca queda uno vacío, que parecería de otro. False si ya hay uno.
        nuevo = self.dir / f"nuevo-{os.getpid()}"
        shutil.rmtree(nuevo, ignore_errors=True)
        nuevo.mkdir()
        (nuevo / "quien").write_text(f"{FIRMA}: {yo['quien']} ({yo['modo']}) {time.strftime('%H:%M')}\n", "utf-8")
        try:
            if not self.viejo.exists():
                os.rename(nuevo, self.viejo)
                return True
        except OSError:
            pass
        shutil.rmtree(nuevo, ignore_errors=True)
        return False

    def borrar_candado(self):
        fuera = self.dir / f"fuera-{os.getpid()}"
        for _ in range(20):
            try:
                os.rename(self.viejo, fuera)
                break
            except OSError:  # alguien lo está leyendo; si no se puede, lo quita el siguiente que mire la cola
                time.sleep(0.05)
        shutil.rmtree(fuera, ignore_errors=True)

    def ajeno(self):
        """Qué dice el candado de un script suelto, o None."""
        if not self.viejo.exists() or self.es_mio():
            return None
        try:
            texto = " ".join(f"{f.name}: {f.read_text('utf-8', 'replace').strip()}" for f in self.viejo.iterdir())
            edad = f"desde {time.strftime('%H:%M', time.localtime(self.viejo.stat().st_mtime))}"
        except OSError:
            return None  # lo acaban de soltar
        return f"MIDIENDO.lock de otro script, {edad} ({texto or 'vacío'})"

    def estorba(self, lista, yo):
        for e in lista:
            if e["id"] == yo["id"]:
                break
            if (e["modo"], yo["modo"]) not in JUNTOS:
                return linea(e)
        if not any(e["desde"] for e in lista):
            if not self.poner_candado(yo):
                return self.ajeno() or "MIDIENDO.lock"
        return None

    def esperar(self, modo, quien, minutos, prioridad, en_cola=lambda: None):
        pid = os.getpid()
        yo = {"id": f"{time.time_ns()}-{pid}", "quien": quien, "modo": modo, "prioridad": prioridad, "llegada": time.time(), "desde": None,
              "hasta": None, "procesos": {str(pid): nacido(pid)}}
        with self.cola() as lista:
            self.recuperar_puesto(lista, yo)
        en_cola()
        limite, dicho, paso = time.time() + minutos * 60, None, 0
        try:
            while True:
                with self.cola() as lista:
                    motivo = self.estorba(lista, yo)
                    if motivo is None:
                        for e in lista:
                            if e["id"] == yo["id"]:
                                e["desde"] = yo["desde"] = time.time()
                        break
                if motivo != dicho:
                    print(f"[turno] {hora()} espero a {motivo}", file=sys.stderr, flush=True)
                    dicho = motivo
                if time.time() > limite:
                    with self.cola():
                        self.guardar_puesto(yo)
                    sys.exit(f"[turno] sin turno tras {minutos} min; no se ha ejecutado nada")
                time.sleep(POLL_BACKOFF[min(paso, len(POLL_BACKOFF) - 1)])
                paso += 1
        except BaseException:
            self.quitar(yo["id"])
            raise
        print(f"[turno] {hora()} {quien}: {modo} (esperó {round(yo['desde'] - yo['llegada'])} s)", file=sys.stderr, flush=True)
        return yo

    def cambiar(self, ident, **campos):
        with self.cola() as lista:
            for e in lista:
                if e["id"] == ident:
                    e.update(campos)

    def quitar(self, ident):
        with self.cola() as lista:
            lista[:] = [e for e in lista if e["id"] != ident]


def hora(t=None):
    return time.strftime("%H:%M:%S", time.localtime(t))


def orden(e):
    return e["llegada"] + PRIORIDADES[e.get("prioridad", "normal")]


def linea(e, detalle=False):
    fin = f", caduca {hora(e['hasta'])}" if e["hasta"] else ""
    prioridad = "" if e.get("prioridad", "normal") == "normal" else f", prioridad {e['prioridad']}"
    return f"{e['quien']} ({e['modo']}{prioridad}, " + (f"desde {hora(e['desde'])}{fin})" if e["desde"] else f"en cola desde {hora(e['llegada'])})") + \
        ("" if not detalle else " · cogido a mano, sin proceso" if e["hasta"] else f" · proceso {', '.join(e['procesos'])} vivo")


class Arbol:
    """La orden y todo lo que lance, para poder pararlo sin tocar nada más: ni Gradle de otros ni el Oto de Iago."""

    def __init__(self, comando, **opciones):
        if not WINDOWS:
            self.hijo = subprocess.Popen(comando, start_new_session=True, **opciones)
            return
        self.k = _KERNEL32
        self.grupo = _HANDLE(self.k.CreateJobObjectW(None, None))
        # Nace parada y entra en el grupo antes de poder lanzar a nadie.
        self.hijo = subprocess.Popen(comando, creationflags=0x4, **opciones)
        h = _HANDLE(int(self.hijo._handle))
        self.agrupado = bool(self.k.AssignProcessToJobObject(self.grupo, h))
        _NTDLL.NtResumeProcess(h)

    def parar(self):
        if not WINDOWS:
            os.killpg(self.hijo.pid, signal.SIGKILL)
        elif self.agrupado:
            self.k.TerminateJobObject(self.grupo, PASADO_DE_TOPE)
        else:
            self.hijo.kill()
        self.hijo.wait()


def ejecutar(turno, args, comando, en_cola=lambda: None, empieza=lambda: None, **salida):
    programa = shutil.which(comando[0])
    if not programa:
        sys.exit(f"No encuentro «{comando[0]}»")
    if os.environ.get("OTO_TURNO"):  # ya dentro de un turno
        return subprocess.call([programa, *comando[1:]])
    yo = turno.esperar(args.accion, args.quien, args.espera, args.prioridad, en_cola)
    try:
        empieza()
        arbol = Arbol([programa, *comando[1:]], env={**os.environ, "OTO_TURNO": args.accion}, **salida)
        # También el pid de la orden: si matan a este script, el turno dura lo que dure ella.
        turno.cambiar(yo["id"], procesos={**yo["procesos"], str(arbol.hijo.pid): nacido(arbol.hijo.pid)})
        limite = time.time() + args.tope * 60
        while True:
            try:
                return arbol.hijo.wait(max(0, limite - time.time()))
            except KeyboardInterrupt:
                if not WINDOWS:
                    os.killpg(arbol.hijo.pid, signal.SIGINT)  # en Windows ya le ha llegado también a ella
            except subprocess.TimeoutExpired:
                print(f"[turno] {hora()} {args.quien}: pasa del tope de {args.tope:g} min, lo paro", file=sys.stderr, flush=True)
                arbol.parar()
                return PASADO_DE_TOPE
    finally:
        turno.quitar(yo["id"])
        print(f"[turno] {hora()} {args.quien}: suelto", file=sys.stderr, flush=True)


# --- Trabajos sueltos: una carpeta por trabajo, con ficha.json y salida.log

def leer_ficha(carpeta_trabajo):
    for _ in range(40):
        try:
            return json.loads((carpeta_trabajo / "ficha.json").read_text("utf-8"))
        except PermissionError:  # la están cambiando
            time.sleep(0.05)
    raise OSError(f"no se puede leer {carpeta_trabajo}")


def apuntar(carpeta_trabajo, **campos):
    ficha = {**(leer_ficha(carpeta_trabajo) if (carpeta_trabajo / "ficha.json").exists() else {}), **campos}
    tmp = carpeta_trabajo / "ficha.tmp"
    tmp.write_text(json.dumps(ficha, ensure_ascii=False, indent=1), "utf-8")
    for _ in range(40):
        try:
            return os.replace(tmp, carpeta_trabajo / "ficha.json")
        except PermissionError:  # la están leyendo
            time.sleep(0.05)
    raise OSError(f"no se puede escribir en {carpeta_trabajo}")


def _lanzar_suelto_wmi(orden, entorno):
    # Lo crea Windows (WMI) con este mismo entorno y una consola oculta, que heredan sus órdenes.
    guion = """$d = [Console]::In.ReadToEnd() | ConvertFrom-Json
$i = New-CimInstance -ClientOnly -Namespace root/cimv2 -ClassName Win32_ProcessStartup -Property @{ CreateFlags = [uint32]16; ShowWindow = [uint16]0; EnvironmentVariables = [string[]]$d.entorno }
$r = Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{ CommandLine = $d.orden; CurrentDirectory = $d.carpeta; ProcessStartupInformation = $i }
exit $r.ReturnValue"""
    datos = json.dumps({"orden": subprocess.list2cmdline(orden), "carpeta": os.getcwd(), "entorno": [f"{k}={v}" for k, v in entorno.items()]})
    r = subprocess.run(["powershell", "-NoProfile", "-NonInteractive", "-Command", guion], input=datos, capture_output=True, text=True, encoding="ascii")
    if r.returncode:
        sys.exit(f"No se pudo lanzar suelto (código {r.returncode}) {r.stderr.strip()}")


def lanzar_suelto(orden, entorno):
    """Un proceso que no cuelga de esta sesión: ni de su árbol ni de su grupo de Windows, que se paran con ella."""
    if not WINDOWS:
        subprocess.Popen(orden, env=entorno, stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
        return
    flags = (
        subprocess.CREATE_NEW_PROCESS_GROUP
        | subprocess.DETACHED_PROCESS
        | subprocess.CREATE_NO_WINDOW
        | getattr(subprocess, "CREATE_BREAKAWAY_FROM_JOB", 0x01000000)
    )
    try:
        subprocess.Popen(
            orden,
            env=entorno,
            stdin=subprocess.DEVNULL,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            close_fds=True,
            creationflags=flags,
        )
        return
    except OSError:
        _lanzar_suelto_wmi(orden, entorno)


def podar_trabajos(turno, max_edad_s=TRABAJOS_MAX_EDAD_S, conservar=TRABAJOS_CONSERVAR):
    """Borra trabajos acabados de hace más de 7 días, conservando siempre los últimos 50."""
    raiz = turno.dir / "trabajos"
    if not raiz.exists():
        return
    ahora = time.time()
    acabados = []
    for ficha_path in raiz.glob("*/ficha.json"):
        try:
            ficha = json.loads(ficha_path.read_text("utf-8"))
        except (OSError, ValueError):
            continue
        fin = ficha.get("fin")
        if fin:
            acabados.append((fin, ficha_path.parent))
    if len(acabados) <= conservar:
        return
    acabados.sort(key=lambda par: par[0])
    for fin, carpeta_trabajo in acabados[:-conservar]:
        if ahora - fin > max_edad_s:
            shutil.rmtree(carpeta_trabajo, ignore_errors=True)


def soltar_trabajo(turno, args, comando):
    if not shutil.which(comando[0]):
        sys.exit(f"No encuentro «{comando[0]}»")
    podar_trabajos(turno)
    nombre = f"{_sanear(args.quien)}-{time.strftime('%d-%H%M%S')}-{os.getpid()}"
    t = turno.dir / "trabajos" / nombre
    t.mkdir(parents=True)
    apuntar(t, id=nombre, quien=args.quien, accion=args.accion, prioridad=args.prioridad, espera=args.espera, tope=args.tope,
            comando=comando, carpeta=os.getcwd(), lanzado=time.time(), proceso=None, en_cola=None, empezo=None, fin=None, codigo=None)
    lanzar_suelto([sys.executable, str(Path(__file__).resolve()), "_trabajo", str(t)],
                  {**{k: v for k, v in os.environ.items() if k != "OTO_TURNO"}, "OTO_TURNO_DIR": str(turno.dir.parent)})
    limite = time.time() + 30
    while not ((f := leer_ficha(t))["en_cola"] or f["fin"]):
        if time.time() > limite:
            sys.exit(f"El trabajo no ha llegado a la cola en 30 s. Registro: {t}")
        time.sleep(0.05)
    print(f"{nombre}: en la cola y suelto.\nRecógelo con: python tools/turno.py resultado {nombre} --esperar\nRegistro: {t / 'salida.log'}")


def hacer_trabajo(turno, t):
    ficha = leer_ficha(t)
    with open(t / "salida.log", "a", encoding="utf-8", buffering=1) as log:
        sys.stdout = sys.stderr = log
        codigo = 1
        try:
            apuntar(t, proceso=[os.getpid(), nacido(os.getpid())])
            os.chdir(ficha["carpeta"])
            codigo = ejecutar(turno, argparse.Namespace(**ficha), ficha["comando"], lambda: apuntar(t, en_cola=time.time()),
                              lambda: apuntar(t, empezo=time.time()), stdin=subprocess.DEVNULL, stdout=log, stderr=log)
        except SystemExit as e:
            print(e.code, file=log)
        except BaseException:
            import traceback
            traceback.print_exc(file=log)
        finally:
            apuntar(t, fin=time.time(), codigo=codigo)


def situacion(f):
    vivo = f["proceso"] and nacido(f["proceso"][0]) == f["proceso"][1]
    if f["fin"]:
        texto = f"acabó a las {hora(f['fin'])} con código {f['codigo']}" + (f", tardó {round(f['fin'] - f['empezo'])} s" if f["empezo"] else " sin llegar a ejecutarse")
        return f["codigo"], texto
    if not vivo and time.time() - f["lanzado"] > 30:
        return PERDIDO, "murió " + (f"ejecutando (desde {hora(f['empezo'])}): puede estar a medias" if f["empezo"] else "esperando: relánzalo igual y recupera su puesto")
    return PENDIENTE, f"ejecutándose desde {hora(f['empezo'])}" if f["empezo"] else "en la cola"


def _sanear(quien):
    return re.sub(r"[^A-Za-z0-9_-]", "_", quien)


def _fichas_por_mtime(carpeta_trabajos, patron="*/ficha.json"):
    if not carpeta_trabajos.is_dir():
        return []
    rutas = []
    for f in carpeta_trabajos.glob(patron):
        try:
            rutas.append((f.stat().st_mtime_ns, f))
        except OSError:
            pass
    rutas.sort(key=lambda x: x[0], reverse=True)
    return [f for _, f in rutas]


def _buscar_trabajo(carpeta_trabajos, cual):
    if cual not in ("", ".", "..") and Path(cual).name == cual:
        exacta = carpeta_trabajos / cual
        if (exacta / "ficha.json").is_file():
            return exacta
    prefijo = _sanear(cual)
    mejor = None
    for f in _fichas_por_mtime(carpeta_trabajos, f"{prefijo}-*/ficha.json"):
        try:
            ficha = leer_ficha(f.parent)
        except (OSError, ValueError):
            continue
        if cual in (ficha.get("id"), ficha.get("quien")):
            lanzado = ficha.get("lanzado") or 0
            if mejor is None or lanzado > mejor[0]:
                mejor = (lanzado, f.parent)
    return mejor[1] if mejor else None


def resultado(turno, args):
    trabajos_dir = turno.dir / "trabajos"
    if not args.cual:
        recientes = _fichas_por_mtime(trabajos_dir)[:30]
        trabajos = []
        for f in recientes:
            try:
                trabajos.append(leer_ficha(f.parent))
            except (OSError, ValueError):
                continue
        trabajos.sort(key=lambda f: f.get("lanzado") or 0)
        print("\n".join(f"{f['id']}: {situacion(f)[1]}" for f in trabajos) or "no hay trabajos sueltos")
        return 0
    t = _buscar_trabajo(trabajos_dir, args.cual)
    if t is None:
        sys.exit(f"No hay ningún trabajo suelto de «{args.cual}»")
    paso = 0
    while True:
        ficha = leer_ficha(t)
        s = situacion(ficha)
        if not (s[0] == PENDIENTE and not ficha["fin"] and args.esperar):
            break
        time.sleep(POLL_BACKOFF[min(paso, len(POLL_BACKOFF) - 1)])
        paso += 1
    log = t / "salida.log"
    lineas = log.read_text("utf-8", "replace").splitlines() if log.exists() else []
    print("\n".join(lineas[-args.lineas:]))
    print(f"[turno] {t.name}: {s[1]}. Registro ({len(lineas)} líneas): {log}")
    return s[0]


def main():
    for salida in filter(None, (sys.stdout, sys.stderr)):
        salida.reconfigure(encoding="utf-8", errors="replace")
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="accion", required=True)
    sub.add_parser("estado")
    for modo in MODOS:
        s = sub.add_parser(modo)
        s.add_argument("--quien", required=True)
        s.add_argument("--espera", type=float, default=ESPERA_MIN, help="minutos máximos en cola")
        s.add_argument("--tope", type=float, default=TOPE_MIN, help="minutos máximos ejecutando")
        s.add_argument("--suelto", action="store_true", help="sigue aunque se pare esta sesión")
        s.add_argument("--prioridad", choices=PRIORIDADES, default="normal")
        s.add_argument("orden", nargs=argparse.REMAINDER)
    s = sub.add_parser("coger")
    s.add_argument("modo", choices=MODOS)
    s.add_argument("--quien", required=True)
    s.add_argument("--max", type=float, required=True, help="minutos hasta que caduca")
    s.add_argument("--espera", type=float, default=ESPERA_MIN)
    s.add_argument("--prioridad", choices=PRIORIDADES, default="normal")
    s = sub.add_parser("soltar")
    s.add_argument("--quien", required=True)
    s = sub.add_parser("resultado")
    s.add_argument("cual", nargs="?", help="el nombre del trabajo o su --quien (el último)")
    s.add_argument("--esperar", action="store_true")
    s.add_argument("--lineas", type=int, default=40)
    s = sub.add_parser("_trabajo")
    s.add_argument("trabajo", type=Path)
    args = p.parse_args()
    turno = Turno(carpeta())

    if args.accion == "estado":
        with turno.cola() as lista:
            lineas = [linea(e, detalle=True) for e in lista]
        ajeno = turno.ajeno()
        print("\n".join(([ajeno] if ajeno else []) + lineas) or "libre")
        if ajeno:
            print("Ese candado no dice su proceso: si crees que nadie lo usa, pregunta a su hilo antes de borrarlo.")
    elif args.accion == "coger":
        yo = turno.esperar(args.modo, args.quien, args.espera, args.prioridad)
        turno.cambiar(yo["id"], hasta=time.time() + args.max * 60)
    elif args.accion == "soltar":
        with turno.cola() as lista:
            mios = [e for e in lista if e["quien"] == args.quien and e["hasta"]]
            lista[:] = [e for e in lista if e not in mios]
        print("suelto" if mios else f"{args.quien} no tenía ningún turno cogido a mano (¿caducó?)")
    elif args.accion == "resultado":
        return resultado(turno, args)
    elif args.accion == "_trabajo":
        hacer_trabajo(turno, args.trabajo)
    else:
        comando = args.orden[1:] if args.orden[:1] == ["--"] else args.orden
        if not comando:
            sys.exit("Falta la orden: turno.py compilar --quien nombre -- <orden...>")
        return soltar_trabajo(turno, args, comando) if args.suelto else ejecutar(turno, args, comando)


if __name__ == "__main__":
    sys.exit(main())
