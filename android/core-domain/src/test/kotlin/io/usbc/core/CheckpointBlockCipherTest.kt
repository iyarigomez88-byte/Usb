package io.usbc.core

import org.junit.Assert.*
import org.junit.Test
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator

class CheckpointBlockCipherTest {
    private val generation = "ae2297e4-9c5b-4df1-b657-6c8d8a470931"
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val fixture = "synthetic-fixture-no-real-secret".toByteArray()
    @Test fun authenticatesAndRestoresSyntheticBlock() {
        val block = CheckpointBlockCipher.seal(key, fixture, fixture.size, generation, 0)
        assertArrayEquals(fixture, CheckpointBlockCipher.open(key, block, generation, 0))
        assertFalse(block.ciphertext.contentEquals(fixture))
    }
    @Test fun randomizesIvAcrossEncryptions() {
        val a = CheckpointBlockCipher.seal(key, fixture, fixture.size, generation, 0)
        val b = CheckpointBlockCipher.seal(key, fixture, fixture.size, generation, 0)
        assertFalse(a.iv.contentEquals(b.iv)); assertFalse(a.ciphertext.contentEquals(b.ciphertext))
    }
    @Test fun rejectsReorderedBlock() {
        val block = CheckpointBlockCipher.seal(key, fixture, fixture.size, generation, 0)
        try { CheckpointBlockCipher.open(key, block, generation, 1); fail("ordinal not authenticated") }
        catch (_: GeneralSecurityException) { }
    }
    @Test fun rejectsTamperingAndWrongGeneration() {
        val block = CheckpointBlockCipher.seal(key, fixture, fixture.size, generation, 0)
        try { CheckpointBlockCipher.open(key, block, "ae2297e4-9c5b-4df1-b657-6c8d8a470932", 0); fail("generation") }
        catch (_: GeneralSecurityException) { }
        block.ciphertext[0] = (block.ciphertext[0].toInt() xor 1).toByte()
        try { CheckpointBlockCipher.open(key, block, generation, 0); fail("tampering") }
        catch (_: GeneralSecurityException) { }
    }
}
