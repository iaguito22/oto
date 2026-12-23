package io.github.iaguito22.oto.desktop.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DesktopOnnxAccelerationTest {

    @Test
    fun beatModelRunsOnOurLowPriorityThreadsOnly() {
        assertEquals(1, DesktopOnnxBeatModel.computeWorkers(2))
        assertEquals(1, DesktopOnnxBeatModel.computeWorkers(4))
        assertEquals("i5-9600K: 6 núcleos sin HT", 1, DesktopOnnxBeatModel.computeWorkers(6))
        assertEquals(2, DesktopOnnxBeatModel.computeWorkers(8))
        assertEquals(2, DesktopOnnxBeatModel.computeWorkers(32))
        // Con más de uno, ONNX crea hilos nativos a prioridad normal.
        assertEquals(1, DesktopOnnxBeatModel.INTRA_THREADS)
    }

    @Test
    fun cpuStemsLeaveMostOfTheProcessorFree() {
        assertEquals(2, DesktopOnnxStemSeparator.cpuThreads(4))
        assertEquals("i5-9600K: 6 núcleos sin HT", 2, DesktopOnnxStemSeparator.cpuThreads(6))
        assertEquals(2, DesktopOnnxStemSeparator.cpuThreads(8))
        assertEquals(4, DesktopOnnxStemSeparator.cpuThreads(16))
        assertEquals(4, DesktopOnnxStemSeparator.cpuThreads(32))
    }

    @Test
    fun gpuProviderDetectsSupportedDesktopPlatformsAndSkipsDebugLayers() {
        val winX64 = DesktopOnnxGpuProvider.detectPlatform("Windows 11", "amd64")
        assertNotNull(winX64)
        assertEquals("win-x64", winX64!!.rid)
        assertEquals("onnxruntime_providers_webgpu.dll", winX64.mainLibName)

        val linuxX64 = DesktopOnnxGpuProvider.detectPlatform("Linux", "amd64")
        assertNotNull(linuxX64)
        assertEquals("linux-x64", linuxX64!!.rid)
        assertEquals("libonnxruntime_providers_webgpu.so", linuxX64.mainLibName)

        val macArm = DesktopOnnxGpuProvider.detectPlatform("Mac OS X", "aarch64")
        assertNotNull(macArm)
        assertEquals("osx-arm64", macArm!!.rid)

        assertNull(DesktopOnnxGpuProvider.detectPlatform("Windows 11", "x86"))

        // Debe extraer la librería principal y dxcompiler/D3D12Core pero omitir la capa debug y otros RIDs.
        assertEquals(
            "onnxruntime_providers_webgpu.dll",
            DesktopOnnxGpuProvider.shouldExtractEntry("win-x64", "runtimes/win-x64/native/onnxruntime_providers_webgpu.dll"),
        )
        assertEquals(
            "D3D12/D3D12Core.dll",
            DesktopOnnxGpuProvider.shouldExtractEntry("win-x64", "runtimes/win-x64/native/D3D12/D3D12Core.dll"),
        )
        assertNull(
            DesktopOnnxGpuProvider.shouldExtractEntry("win-x64", "runtimes/win-x64/native/D3D12/d3d12SDKLayers.dll"),
        )
        assertNull(
            DesktopOnnxGpuProvider.shouldExtractEntry("win-x64", "runtimes/linux-x64/native/libonnxruntime_providers_webgpu.so"),
        )
    }

    @Test
    fun gpuProbeLockDistinguishesLiveSiblingProcessFromPreviousCrash() {
        val dir = java.nio.file.Files.createTempDirectory("oto-gpu-probe-test").toFile()
        try {
            // 1. Primer proceso adquiere el lock.
            assertEquals(
                DesktopOnnxGpuProvider.ProbeDecision.Proceed,
                DesktopOnnxGpuProvider.evaluateAndAcquireProbe(dir, currentPid = 1001L) { false },
            )
            // 2. Un proceso hermano (LongBridgeWorker) ve el lock de PID 1001 vivo: usa CPU esta vez sin desactivar GPU.
            assertEquals(
                DesktopOnnxGpuProvider.ProbeDecision.BusyUseCpuForNow,
                DesktopOnnxGpuProvider.evaluateAndAcquireProbe(dir, currentPid = 2002L) { pid -> pid == 1001L },
            )
            assertEquals(false, java.io.File(dir, "disabled.flag").exists())

            // 3. Si PID 1001 murió con el lock puesto (crash nativo real), el siguiente proceso desactiva WebGPU.
            assertEquals(
                DesktopOnnxGpuProvider.ProbeDecision.Disabled,
                DesktopOnnxGpuProvider.evaluateAndAcquireProbe(dir, currentPid = 3003L) { false },
            )
            assertEquals(true, java.io.File(dir, "disabled.flag").exists())
            assertEquals(false, java.io.File(dir, "probe.lock").exists())

            // 4. Con verified.ok siempre procede.
            java.io.File(dir, "disabled.flag").delete()
            java.io.File(dir, "verified.ok").writeText("0.6.0")
            assertEquals(
                DesktopOnnxGpuProvider.ProbeDecision.Proceed,
                DesktopOnnxGpuProvider.evaluateAndAcquireProbe(dir, currentPid = 4004L) { false },
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun gpuDisabledByPreviousCrashIsNotTheInitialProvider() {
        val spec = DesktopOnnxGpuProvider.detectPlatform() ?: return
        if (!System.getenv(DesktopOnnxGpuProvider.ENV_LIB_OVERRIDE).isNullOrBlank()) return
        val cache = java.nio.file.Files.createTempDirectory("oto-gpu-usable-test").toFile()
        try {
            val dir = java.io.File(cache, "onnx-ep/webgpu-${DesktopOnnxGpuProvider.EP_VERSION}/${spec.rid}").apply { mkdirs() }
            assertEquals(false, DesktopOnnxGpuProvider.likelyUsable(cache))
            java.io.File(dir, "ready.ok").writeText("ok")
            (spec.requiredRelativePaths + spec.mainLibName).forEach { rel ->
                java.io.File(dir, rel).apply { parentFile.mkdirs() }.writeText("x")
            }
            assertNotNull(DesktopOnnxGpuProvider.installedLibrary(cache))
            assertEquals(true, DesktopOnnxGpuProvider.likelyUsable(cache))
            // Un cierre anterior del driver: la librería sigue en disco, pero la primera separación irá por CPU.
            java.io.File(dir, "disabled.flag").writeText("previous_probe_crash_pid_1")
            assertNotNull(DesktopOnnxGpuProvider.installedLibrary(cache))
            assertEquals(false, DesktopOnnxGpuProvider.likelyUsable(cache))
        } finally {
            cache.deleteRecursively()
        }
    }
}
