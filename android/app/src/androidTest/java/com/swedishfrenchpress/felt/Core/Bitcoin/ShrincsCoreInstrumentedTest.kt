package com.swedishfrenchpress.felt.Core.Bitcoin

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** SHRINCSnet's engine, built from the iPhone's Rust core, answers on the phone as it does there. */
@RunWith(AndroidJUnit4::class)
class ShrincsCoreInstrumentedTest {
    private val directory = File(
        InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
        "shrincs-${UUID.randomUUID()}",
    )

    @After
    fun tearDown() {
        directory.deleteRecursively()
    }

    /** The same seeds make the same address as on the iPhone, byte for byte. */
    @Test
    fun theAddressIsTheIPhonesForTheSameSeeds() {
        val request = """{"op":"describe","shrincs_seed":"${"07".repeat(48)}",""" +
            """"p521_seed":"${"08".repeat(32)}","state_dir":"${directory.path}"}"""
        val answer = Json.parseToJsonElement(ShrincsCore.call(request)).jsonObject
        val ok = answer.getValue("ok").jsonObject
        assertEquals(
            "tb1zff6w7e5uyqg4th3czpxl7enmgs5qspw5a5lmzaxdnv05djqa40cspgpgur",
            ok.getValue("address").jsonPrimitive.content,
        )
        assertEquals("stateless", ok.getValue("signing").jsonObject.getValue("kind").jsonPrimitive.content)
    }
}
