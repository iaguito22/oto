package io.github.iaguito22.oto.desktop.playback

import io.github.iaguito22.oto.desktop.isWindowsDesktop
import io.github.iaguito22.oto.desktop.JavaMode
import io.github.iaguito22.oto.dj.DjBridgeRenderer
import io.github.iaguito22.oto.dj.DjBridgeSpec
import io.github.iaguito22.oto.dj.DjBridgeStyle
import io.github.iaguito22.oto.dj.LyricLoopPlanSpec
import io.github.iaguito22.oto.dj.RenderedDjBridge
import io.github.iaguito22.oto.dj.StemTransitionRole
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier
import kotlin.math.PI
import kotlin.math.sin

/**
 * DJ Club largo en un proceso aparte (Iago, 12/12: «subimos la memoria del PC, pero si no se usa DJ Club, que no me
 * consuma más RAM que antes»): el plan llega entero al otro proceso, este tiene 1,5 GB y su puente es el mismo que
 * saldría en Oto.
 */
class LongBridgeWorkerTest {
    /** Todos los campos con valores que no son los de por defecto. */
    private val fullSpec = DjBridgeSpec(
        style = DjBridgeStyle.ClubMashup, preRollStartMs = 101_000L, cueOutStartMs = 104_800L, cueOutEndMs = 166_000L,
        entryInMs = 12_345L, dryBResumeMs = 80_001L, preRollMs = 3_801L, postRollMs = 4_002L, transitionDurationMs = 61_935L,
        bpmA = 124.00000000000001, bpmB = 0.1 + 0.2, tempoMatchRatio = 0.9876543210123, bassSwapFrac = 0.333333f,
        echoDelayMs = 361.5, reverbRoom = 0.71f, cutoffStartHz = 66.6f, cutoffEndHz = 2_401f, pickupMs = 250L,
        silenceMs = 160L, kickShiftMs = -12.75, beatAligned = true, incomingGainMatch = 1.07f,
        lyricLoop = LyricLoopPlanSpec(
            phraseText = "«baila» ñ\n\"x\"", outLoopStartMs = 1L, outLoopEndMs = 2L, inPhraseStartMs = 3L, inPhraseEndMs = 4L,
            inEntryMs = 5L, repeats = 3, beatMs = 483.87096774193554, loopDurationMs = 1_935L, doubleSpeedTail = true,
            confidence = 0.61,
        ),
        compatibilityScore = 0.8125, reason = "Club · voz de A sobre B", tempoNote = "estira 2,1 %",
        kickShiftRangeMs = 5_000L..9_000L, outroIncomingOffsetMs = 7_000L, phraseEndCut = true, outgoingTempoRatio = 1.0123,
        loopCellStartMs = 90_000L, loopCellMs = 3_871L, brakeDurationMs = 900L, exitFadeMs = 300L, lastWordAMs = 99_000L,
        useStems = true, stemRole = StemTransitionRole.MashupVocalsAOnB, allowOutroChorusOverlap = true,
        vocalLinesAMs = listOf(100_000L..104_000L, 106_000L..110_500L, 7L..6L), vocalLinesBMs = listOf(20_000L..24_000L),
        verseStartsBMs = listOf(20_000L, 44_000L), introLoopAtBMs = 20_000L, introLoopCellMs = 7_742L, pulseLoopFromMs = 87_000L, pulseLoopUntilBMs = 32_000L,
        softRelay = true, dropCut = true, voiceShiftA = -1,
    )

    private fun fieldsOf(c: Class<*>) = c.declaredFields.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }

    @Test
    fun thePlanArrivesWhole() {
        val json = LongBridgeCodec.spec(fullSpec)
        assertEquals(fullSpec, LongBridgeCodec.spec(org.json.JSONObject(json.toString())))
        // Si se añade un campo al plan y no al envío, falla aquí.
        assertEquals(fieldsOf(DjBridgeSpec::class.java).map { it.name }.sorted(), json.keySet().sorted())
        assertEquals(
            fieldsOf(LyricLoopPlanSpec::class.java).map { it.name }.sorted(),
            json.getJSONObject("lyricLoop").keySet().sorted(),
        )
        // Lo opcional vacío también llega vacío.
        val bare = fullSpec.copy(beatAligned = null, lyricLoop = null, kickShiftRangeMs = null, outroIncomingOffsetMs = null)
        assertEquals(bare, LongBridgeCodec.spec(org.json.JSONObject(LongBridgeCodec.spec(bare).toString())))

        val job = LongBridgeJob(
            spec = fullSpec, outFile = File("a b/ñ.webm"), inFile = File("c.webm"), outgoingDurMs = 200_000L,
            inDurMs = 180_000L, gainA = 0.8912f, gainB = 1.1220f, cacheKeyBase = "x_y_club", stemsDir = File("stems"),
            budgetMs = 140_000L, parentPid = 42L, stems = false,
        )
        assertEquals(
            job.copy(outFile = job.outFile.absoluteFile, inFile = job.inFile.absoluteFile, stemsDir = job.stemsDir.absoluteFile),
            LongBridgeCodec.job(org.json.JSONObject(LongBridgeCodec.job(job).toString())),
        )
    }

    @Test
    fun theInstalledAppIsLaunchedAsItIsWithMoreMemory() {
        val dir = File("build/tmp/long_bridge_launch_${System.nanoTime()}").apply { mkdirs() }
        try {
            val exe = File(dir, "Oto.exe").apply { writeText("") }
            val packaged = LongBridgeWorker.launch(exe.path, "irrelevante")!!
            assertEquals(listOf(exe.absolutePath), packaged.command(dir))
            assertEquals(mapOf("_JAVA_OPTIONS" to LongBridgeWorker.HEAP_OPTION), packaged.env)
            val linux = LongBridgeWorker.launch(File(dir, "Oto").apply { writeText("") }.path, null)!!
            assertEquals(mapOf("_JAVA_OPTIONS" to LongBridgeWorker.HEAP_OPTION), linux.env)

            val java = File(dir, "java").apply { writeText("") }
            val dev = LongBridgeWorker.launch(java.path, "C:\\a b\\x.jar;C:\\y.jar")!!
            val cmd = dev.command(dir)
            assertEquals(LongBridgeWorker.HEAP_OPTION, cmd[1])
            assertEquals("io.github.iaguito22.oto.desktop.MainKt", cmd.last())
            assertEquals("-cp \"C:/a b/x.jar;C:/y.jar\"", File(cmd[2].removePrefix("@")).readText().trim())
            assertTrue(dev.env.isEmpty())
            assertNull("sin classpath no se puede", LongBridgeWorker.launch(java.path, ""))
            assertNull("sin ejecutable no se puede", LongBridgeWorker.launch(File(dir, "no-existe").path, "x"))
        } finally {
            dir.deleteRecursively()
        }
    }

    /** Un Java de verdad con el entorno que recibe el Club largo desde un Oto relanzado por «Ahorro de RAM». */
    @Test
    fun theOtherProcessDoesNotInheritTheRamSaverOptions() {
        val dir = File("build/tmp/long_bridge_env_${System.nanoTime()}").apply { mkdirs() }
        try {
            val exe = File(dir, "Oto.exe").apply { writeText("") }
            val launch = LongBridgeWorker.launch(exe.path, null)!!
            val java = File(System.getProperty("java.home"), if (isWindowsDesktop) "bin/java.exe" else "bin/java").path
            val pb = ProcessBuilder(java, "-Xmx512m", "-XX:+UseG1GC", "-XX:+PrintFlagsFinal", "-version").redirectErrorStream(true)
            pb.environment()[JavaMode.ENV] = "-Dsuya=1 -Xmx300m " + JavaMode.SAVER
            pb.environment()[JavaMode.RELAUNCHED] = "1"
            launch.prepare(pb.environment(), dir)
            assertEquals("-Dsuya=1 -Xmx300m " + LongBridgeWorker.HEAP_OPTION, pb.environment()[JavaMode.ENV])
            assertEquals(dir.absolutePath, pb.environment()[LongBridgeWorker.ENV_JOB])
            assertNull(pb.environment()[JavaMode.RELAUNCHED])

            val process = pb.start()
            val text = process.inputStream.bufferedReader().readText()
            assertEquals(text.take(400), 0, process.waitFor())
            fun flag(name: String) = Regex("\\s$name\\s+=\\s+(\\S+)").find(text)?.groupValues?.get(1)
            assertEquals("true", flag("UseG1GC"))
            assertEquals((1_536L shl 20).toString(), flag("MaxHeapSize"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun theOtherProcessRendersTheSameBridgeWithMoreMemory() = runBlocking {
        assumeTrue(DesktopTools.find("ffmpeg") != null)
        val launch = LongBridgeWorker.launch()
        assumeTrue("sin java ni lanzador", launch != null)
        val dir = File("build/tmp/long_bridge_worker_${System.nanoTime()}").apply { mkdirs() }
        try {
            val sr = 48_000
            fun tone(file: File, hz: Double, seconds: Int) {
                val frames = sr * seconds
                val pcm = FloatArray(frames * 2)
                for (i in 0 until frames) {
                    val t = i.toDouble() / sr
                    // Un pulso a 120 BPM sobre el tono, para que haya algo que mezclar.
                    val beat = if ((t * 2.0) % 1.0 < 0.08) 0.3 else 0.0
                    pcm[i * 2] = (0.4 * sin(2.0 * PI * hz * t) + beat).toFloat()
                    pcm[i * 2 + 1] = (0.4 * sin(2.0 * PI * hz * 1.5 * t) + beat).toFloat()
                }
                RenderedDjBridge(pcm, sr, frames, 0, frames, 0L, seconds * 1_000L, fullSpec).writeWavPcm16(file)
            }
            val a = File(dir, "a.wav").also { tone(it, 220.0, 40) }
            val b = File(dir, "b.wav").also { tone(it, 330.0, 40) }
            val spec = DjBridgeSpec(
                style = DjBridgeStyle.SmartFade, preRollStartMs = 10_000L, cueOutStartMs = 13_800L, cueOutEndMs = 21_800L,
                entryInMs = 2_000L, dryBResumeMs = 14_000L, transitionDurationMs = 8_000L, bpmA = 120.0, bpmB = 120.0,
            )
            val job = LongBridgeJob(
                spec = spec, outFile = a, inFile = b, outgoingDurMs = 40_000L, inDurMs = 40_000L, gainA = 0.9f, gainB = 1.1f,
                cacheKeyBase = "prueba", stemsDir = File(dir, "stems"), budgetMs = 60_000L, stems = false,
            )
            var why = ""
            val far = LongBridgeWorker.render(job, File(dir, "trabajo"), launch) { why = it }
            assertNotNull("el otro proceso no dejó el puente: $why", far)
            far!!
            assertTrue("el otro proceso tiene 1,5 GB (${far.maxHeapMb} MB)", far.maxHeapMb >= 1_400L)

            val (sliceA, sliceB) = decodeBridgeSlices(spec, a, b, 40_000L, 40_000L)!!
            val near = DjBridgeRenderer.renderSliceBridge(
                spec = spec, sliceA = sliceA.stereoPcm, sliceAOriginMs = sliceA.originMs, sliceB = sliceB.stereoPcm,
                sliceBOriginMs = sliceB.originMs, gainA = 0.9f, gainB = 1.1f,
            )
            val (sync, syncOrigin) = bridgeSyncRef(near, sliceB)
            assertTrue(near.stereoPcm.size > sr * 10)
            assertArrayEquals("mismo puente, muestra a muestra", near.stereoPcm, far.bridge.stereoPcm, 0f)
            val none = FloatArray(0)
            assertEquals(near.copy(stereoPcm = none), far.bridge.copy(stereoPcm = none))
            assertArrayEquals(sync, far.syncRef12k, 0f)
            assertEquals(syncOrigin, far.syncRefOriginMs)
            assertTrue("la carpeta del trabajo se borra", File(dir, "trabajo").listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aFailedRenderSaysWhyAndLeavesNothing() = runBlocking {
        val launch = LongBridgeWorker.launch()
        assumeTrue("sin java ni lanzador", launch != null)
        val dir = File("build/tmp/long_bridge_fail_${System.nanoTime()}").apply { mkdirs() }
        try {
            val job = LongBridgeJob(
                spec = fullSpec, outFile = File(dir, "no-existe-a.webm"), inFile = File(dir, "no-existe-b.webm"),
                outgoingDurMs = 200_000L, inDurMs = 200_000L, gainA = 1f, gainB = 1f, cacheKeyBase = "x",
                stemsDir = File(dir, "stems"), budgetMs = 30_000L,
            )
            var why = ""
            assertNull(LongBridgeWorker.render(job, File(dir, "trabajo"), launch) { why = it })
            assertTrue(why, why.startsWith("salida ") && !why.startsWith("salida 0"))
            assertTrue("la carpeta del trabajo se borra", File(dir, "trabajo").listFiles().isNullOrEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }
}
