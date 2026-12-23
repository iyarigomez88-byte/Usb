package io.usbc.core

import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Cifrado autenticado por bloques. La aplicación Android proporciona la clave no exportable. */
object CheckpointBlockCipher {
    const val BLOCK_BYTES = 128 * 1024
    data class Sealed(val iv: ByteArray, val ciphertext: ByteArray)
    private fun aad(generation: String, ordinal: Int): ByteArray {
        require(generation.length == 36 && ordinal in 0..511)
        return "usbc-checkpoint-v1|$generation|$ordinal".toByteArray(Charsets.UTF_8)
    }
    fun seal(key: SecretKey, plaintext: ByteArray, length: Int, generation: String, ordinal: Int): Sealed {
        require(length in 1..minOf(BLOCK_BYTES, plaintext.size))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // El proveedor genera cada IV; nunca se reutiliza deliberadamente ni se especifica al cifrar.
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        require(iv.size == 12)
        cipher.updateAAD(aad(generation, ordinal))
        return Sealed(iv, cipher.doFinal(plaintext, 0, length))
    }
    fun open(key: SecretKey, block: Sealed, generation: String, ordinal: Int): ByteArray {
        require(block.iv.size == 12 && block.ciphertext.size in 17..(BLOCK_BYTES + 16))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, block.iv))
        cipher.updateAAD(aad(generation, ordinal))
        return cipher.doFinal(block.ciphertext).also { require(it.size in 1..BLOCK_BYTES) }
    }
}
