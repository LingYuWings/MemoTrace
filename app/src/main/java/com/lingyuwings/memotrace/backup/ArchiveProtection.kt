package com.lingyuwings.memotrace.backup

import com.google.gson.JsonObject
import java.io.IOException
import java.security.SecureRandom
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal class InvalidBackupException : IOException()
internal class BackupPasswordException : IOException()
internal class BackupVersionException : IOException()

internal fun valid(condition: Boolean) {
    if (!condition) throw InvalidBackupException()
}

internal const val JOURNAL_FORMAT = "MemoTraceJournal"
private const val PROTECTION = "AES-256-GCM"
private const val ITERATIONS = 600_000
private const val IV_BYTES = 12
private const val TAG_BITS = 128
private val random = SecureRandom()

/** The unencrypted header only describes the format. Each record authenticates the header and its path. */
internal class ArchiveProtection private constructor(
    val header: ByteArray,
    private val key: SecretKeySpec?,
    val version: Int,
) {
    val encrypted: Boolean get() = key != null

    fun entryName(name: String): String = if (key == null) name else "$name.enc"

    fun encode(name: String, plain: ByteArray): ByteArray {
        if (key == null) return plain
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        return iv + cipher(name, Cipher.ENCRYPT_MODE, iv).doFinal(plain)
    }

    fun decode(name: String, data: ByteArray): ByteArray {
        if (key == null) return data
        valid(data.size >= IV_BYTES + TAG_BITS / 8)
        return try {
            cipher(name, Cipher.DECRYPT_MODE, data.copyOf(IV_BYTES)).doFinal(data, IV_BYTES, data.size - IV_BYTES)
        } catch (_: BadPaddingException) {
            throw BackupPasswordException()
        }
    }

    private fun cipher(name: String, mode: Int, iv: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG_BITS, iv))
            updateAAD(header)
            updateAAD(name.encodeToByteArray())
        }

    companion object {
        fun create(password: CharArray?, format: String = "MemoTrace", version: Int = 1): ArchiveProtection {
            val header = JsonObject().apply {
                addProperty("format", format)
                addProperty("version", version)
                addProperty("encryption", if (password == null) "none" else PROTECTION)
                if (password != null) {
                    addProperty("kdf", "PBKDF2WithHmacSHA256")
                    addProperty("iterations", ITERATIONS)
                    addProperty("salt", ByteArray(16).also(random::nextBytes).toHexString())
                }
            }
            return open(header.toString().encodeToByteArray(), password, format)
        }

        fun open(bytes: ByteArray, password: CharArray?, expectedFormat: String = "MemoTrace"): ArchiveProtection {
            val header = parseRecord(bytes)
            valid(header.string("format") == expectedFormat)
            val version = header.count("version", Int.MAX_VALUE)
            if (version != 1 && !(expectedFormat == JOURNAL_FORMAT && version in 2..3)) throw BackupVersionException()
            when (header.string("encryption")) {
                "none" -> return ArchiveProtection(bytes, null, version)
                PROTECTION -> Unit
                else -> throw BackupVersionException()
            }
            if (password == null || password.isEmpty()) throw BackupPasswordException()
            valid(header.string("kdf") == "PBKDF2WithHmacSHA256")
            valid(header.count("iterations", ITERATIONS) == ITERATIONS)
            val salt = header.string("salt")
            valid(salt.matches(Regex("[0-9a-f]{32}")))
            val spec = PBEKeySpec(password, salt.hexToByteArray(), ITERATIONS, 256)
            val raw = try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
            }
            return try {
                ArchiveProtection(bytes, SecretKeySpec(raw, "AES"), version)
            } finally {
                raw.fill(0)
            }
        }
    }
}
