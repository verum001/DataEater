package com.dataeater.app.ai

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GgufTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun discoveryWithNoFilenameAllowlistAndBoundedHeaders() {
        val main = temp.newFolder()
        val legacy = temp.newFolder()
        val f = main.resolve("My model.GGUF")
        val bytes = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
            .put("GGUF".toByteArray()).putInt(3).putLong(1).putLong(1)
        f.writeBytes(bytes.array())
        main.resolve("weights.safetensors").writeBytes(bytes.array())
        main.resolve("partial.gguf.part").writeBytes(bytes.array())
        assertEquals(listOf(f), ModelDirectories.discover(main, legacy))
        assertTrue(Gguf.custom(f))
        assertEquals(f.name, Gguf.displayName(f))
        assertFalse(Gguf.custom(main.resolve(MoeModel.LFM2.filename)))
        Gguf.checkHeader(f)
        for (invalid in listOf(ByteArray(80), bytes.array().copyOf(10),
            bytes.putLong(8, Long.MAX_VALUE).array().copyOf(), bytes.putLong(8,1).putInt(4,9).array())) {
            f.writeBytes(invalid)
            assertThrows(IllegalArgumentException::class.java) { Gguf.checkHeader(f) }
        }
    }

    private fun plan() = JSONObject().put("arch","lfm2moe").put("experts",32).put("routed",4)
        .put("context",4096).put("budgetMiB",4608).put("microbatch",64).put("mode","cached")
        .put("cacheMiB",1536).put("estimatedWithReserveMiB",4135)

    @Test fun validatesPlanAndActualRuntimeTogether() {
        val ready = plan().put("expertsPerLayer",4)
        val active = Gguf.plan(plan(), 4608)
        active.verifyReady(ready)
        assertThrows(IllegalStateException::class.java) { active.verifyReady(ready.put("cacheMiB",0)) }
        assertThrows(IllegalStateException::class.java) { Gguf.plan(plan(), 4096) }
        for (bad in listOf(plan().put("mode","declined"), plan().put("routed",33),
            plan().put("cacheMiB",1499), plan().put("estimatedWithReserveMiB",5000),
            plan().put("mode","resident"), plan().put("microbatch",1))) {
            assertThrows(IllegalStateException::class.java) { Gguf.plan(bad, 4608) }
        }
        Gguf.plan(plan().put("mode","stream").put("cacheMiB",0),4608)
        Gguf.plan(plan().put("mode","resident").put("cacheMiB",0).put("routed",0).put("experts",0),4608)
    }
}
