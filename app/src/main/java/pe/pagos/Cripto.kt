package pe.pagos

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Una sola clave secreta de 256 bits, creada en el celular con Yape y pasada por QR.
 * De ella salen el nombre del canal y la clave AES-GCM. El servidor solo ve texto cifrado.
 */
class Cripto(private val secreto: ByteArray, val servidor: String) {
    val canal: String = "pg" + derivar("canal").take(20).joinToString("") { "%02x".format(it) }
    private val clave = SecretKeySpec(derivar("cifrado"), "AES")

    private fun derivar(uso: String): ByteArray =
        Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(secreto, "HmacSHA256")); doFinal(uso.toByteArray()) }

    fun cifrar(texto: String): String {
        val iv = ByteArray(12).also(SecureRandom()::nextBytes)
        val c = cipher(Cipher.ENCRYPT_MODE, iv)
        return B64.encodeToString(iv + c.doFinal(texto.toByteArray()))
    }

    /** Devuelve null si el mensaje no fue creado con nuestra clave o fue alterado. */
    fun descifrar(datos: String): String? = runCatching {
        val b = Base64.getUrlDecoder().decode(datos.trim())
        String(cipher(Cipher.DECRYPT_MODE, b.copyOf(12)).doFinal(b, 12, b.size - 12))
    }.getOrNull()

    private fun cipher(modo: Int, iv: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(modo, clave, GCMParameterSpec(128, iv)); updateAAD(canal.toByteArray())
    }

    companion object {
        private const val PREFIJO = "PAGOS2-"
        private val B64 = Base64.getUrlEncoder().withoutPadding()
        /** Código para vincular: clave secreta + dirección del servidor. */
        fun nuevoCodigo(servidor: String): String = PREFIJO + B64.encodeToString(ByteArray(32).also(SecureRandom()::nextBytes)) + "@" + servidor
        /** Si cambia la dirección del servidor se conserva la clave. */
        fun mudar(codigo: String?, servidor: String) = if (desde(codigo) == null) nuevoCodigo(servidor) else codigo!!.trim().substringBefore('@') + "@" + servidor
        fun desde(codigo: String?): Cripto? = runCatching {
            val c = codigo!!.trim(); require(c.startsWith(PREFIJO))
            val (clave, servidor) = c.removePrefix(PREFIJO).split("@", limit = 2)
            require(Regex("https?://[\\w.:-]+").matches(servidor))
            Cripto(Base64.getUrlDecoder().decode(clave).also { require(it.size == 32) }, servidor)
        }.getOrNull()
    }
}
