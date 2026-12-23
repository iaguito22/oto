package io.github.iaguito22.oto.dj.beat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

class BundledBeatModelTest {
    /**
     * Las convoluciones del modelo van en coma flotante con los mismos enteros (`tools/beat-model-conv.py`): mismo
     * resultado bit a bit y un 30 % menos de CPU. ONNX Runtime calcula `ConvInteger` unas diez veces más lento.
     */
    @Test
    fun bundledModelHasNoSlowIntegerConvolutions() {
        val model = NeuralBeats.bundledModel()
        assertNotNull(model)
        assertFalse(String(model!!, Charsets.ISO_8859_1).contains("ConvInteger"))
    }
}
