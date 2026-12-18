package com.dataeater.app.ai

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class MoeModelTest {
    private val lfm = MoeModel.LFM2
    private val room = DeviceMemory.Info(11000, 4135, false)

    @Test fun reviewedFilesOnly() {
        assertTrue(StreamedMoeAiEngine.isModel(File("LFM2-8B-A1B-Q4_K_M.gguf")))
        assertTrue(StreamedMoeAiEngine.isModel(File(StreamedMoeAiEngine.FILE_NAME)))
        assertNull(MoeModel.find("LFM2-8B-A1B-Q3_K_M.gguf"))
        assertNull(MoeModel.find(lfm.filename + ".part"))
        assertEquals(5044779712L, lfm.bytes)
        assertEquals(64, lfm.sha256.length)
    }

    @Test fun fallbackKeepsWideBatchAndRespectsPressure() {
        assertEquals(MoeProfile.LFM_AUTO, lfm.select(true, room))
        for (info in listOf(room.copy(availableMegabytes = 4134), room.copy(isLowMemory = true))) {
            assertEquals(MoeProfile.LFM_STREAM, lfm.select(true, info))
        }
        assertEquals(64, lfm.select(false, room).width)
        assertEquals(64, lfm.select(true, room).width)
        assertEquals(MoeProfile.BASELINE, MoeModel.QWEN4.select(true, room))
        assertThrows(IllegalArgumentException::class.java) {
            lfm.baseline.admit(room.copy(availableMegabytes = 3071))
        }
    }

    @Test fun routingCannotCrossModels() {
        lfm.checkRouting("lfm2moe", 4)
        MoeModel.QWEN4.checkRouting("qwen4exp", 8)
        assertThrows(IllegalStateException::class.java) { lfm.checkRouting("qwen4exp", 4) }
        assertThrows(IllegalStateException::class.java) { lfm.checkRouting("lfm2moe", 8) }
    }
}
