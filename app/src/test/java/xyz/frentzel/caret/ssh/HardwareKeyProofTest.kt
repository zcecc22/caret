package xyz.frentzel.caret.ssh

import java.io.File
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Test

class HardwareKeyProofTest {
    /** The file `tools/verify-key-proof` is tested with is the one Caret writes. */
    @Test
    fun `a proof is the Public Key's line and then its certificates`() {
        val sample = File("../tools/testdata/key-proof-pixel-9-pro.txt").readText()
        val certificates = Regex("-----BEGIN CERTIFICATE-----([^-]+)-----END").findAll(sample)
            .map { Base64.getMimeDecoder().decode(it.groupValues[1]) }.toList()
        assertEquals(sample, proofText(sample.lines().first(), certificates))
    }
}
