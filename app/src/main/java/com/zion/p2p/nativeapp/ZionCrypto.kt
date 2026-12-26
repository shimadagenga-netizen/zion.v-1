package com.zion.p2p.nativeapp

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class ZionIdentity(
    val seed: String,
    val privHex: String,
    val pubHex: String,
    val tag: String,
    val prettyKey: String,
    val isFounderNeo: Boolean
)

object ZionCrypto {
    const val FOUNDER_NEO_SEED_HASH = "c8a751b6f13365ebed37cae5badd347bda0f493eb694ef6fda7a9e7dee6e2b00"
    const val FOUNDER_NEO_PUB = "63dc6258b3fd03027f338c1be916894f9f34f8491b11d3b69d0628cddc180122"

    private val P = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16)
    private val N = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16)
    private val GX = BigInteger("79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798", 16)
    private val GY = BigInteger("483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8", 16)
    private val ZERO = BigInteger.ZERO
    private val ONE = BigInteger.ONE
    private val TWO = BigInteger.valueOf(2)
    private val THREE = BigInteger.valueOf(3)
    private val FOUR = BigInteger.valueOf(4)
    private val SEVEN = BigInteger.valueOf(7)
    private val rng = SecureRandom()

    private val SEED_WORDS = arrayOf(
        "zion", "matrix", "oracle", "trinity", "morpheus", "rabbit", "cipher", "signal",
        "bunker", "bullet", "spoon", "awakens", "neon", "ghost", "shadow", "pulse",
        "vector", "quantum", "nexus", "sentinel", "codec", "prism", "mirror", "echo",
        "vortex", "beacon", "bridge", "relay", "socket", "stream", "tunnel", "orbit",
        "photon", "nebula", "emerald", "sakura", "crystal", "velvet", "aurora", "nova"
    )

    private data class Point(val x: BigInteger, val y: BigInteger)

    private fun mod(a: BigInteger, m: BigInteger = P): BigInteger = a.mod(m)

    private fun pointAdd(p1: Point?, p2: Point?): Point? {
        if (p1 == null) return p2
        if (p2 == null) return p1
        if (p1.x == p2.x) {
            if (p1.y != p2.y) return null
            val s = mod(THREE.multiply(p1.x).multiply(p1.x).multiply(TWO.multiply(p1.y).modInverse(P)))
            val x3 = mod(s.multiply(s).subtract(TWO.multiply(p1.x)))
            val y3 = mod(s.multiply(p1.x.subtract(x3)).subtract(p1.y))
            return Point(x3, y3)
        }
        val s = mod(p2.y.subtract(p1.y).multiply(mod(p2.x.subtract(p1.x)).modInverse(P)))
        val x3 = mod(s.multiply(s).subtract(p1.x).subtract(p2.x))
        val y3 = mod(s.multiply(p1.x.subtract(x3)).subtract(p1.y))
        return Point(x3, y3)
    }

    private fun pointMul(k: BigInteger, pt: Point = Point(GX, GY)): Point? {
        var r: Point? = null
        var q: Point? = pt
        var n = k.mod(N)
        while (n > ZERO) {
            if (n.testBit(0)) r = pointAdd(r, q)
            q = pointAdd(q, q)
            n = n.shiftRight(1)
        }
        return r
    }

    private fun liftX(x: BigInteger): Point? {
        if (x >= P) return null
        val c = mod(x.modPow(THREE, P).add(SEVEN))
        val y = c.modPow(P.add(ONE).divide(FOUR), P)
        if (mod(y.multiply(y)) != c) return null
        val evenY = if (!y.testBit(0)) y else P.subtract(y)
        return Point(x, evenY)
    }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)
    fun sha256Hex(text: String): String = bytesToHex(sha256(text.toByteArray(Charsets.UTF_8)))

    fun bytesToHex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            out[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return out
    }

    private fun bigTo32(n: BigInteger): ByteArray {
        val hex = n.toString(16).padStart(64, '0')
        return hexToBytes(hex.takeLast(64))
    }

    private fun bytesToBig(b: ByteArray): BigInteger = BigInteger(1, b)

    private fun taggedHash(tag: String, msg: ByteArray): ByteArray {
        val th = sha256(tag.toByteArray(Charsets.UTF_8))
        val buf = ByteArray(th.size * 2 + msg.size)
        System.arraycopy(th, 0, buf, 0, th.size)
        System.arraycopy(th, 0, buf, th.size, th.size)
        System.arraycopy(msg, 0, buf, th.size * 2, msg.size)
        return sha256(buf)
    }

    fun normalizeSeed(phrase: String): String =
        phrase.trim().lowercase().replace(Regex("\\s+"), " ")

    fun generateSeed12(): String {
        val words = Array(12) { SEED_WORDS[rng.nextInt(SEED_WORDS.size)] }
        return words.joinToString(" ")
    }

    fun privToPubHex(privHex: String): String {
        val pt = pointMul(BigInteger(privHex, 16)) ?: error("Invalid private key")
        return pt.x.toString(16).padStart(64, '0')
    }

    fun deriveIdentityFromSeed(seedPhrase: String): ZionIdentity {
        val norm = normalizeSeed(seedPhrase)
        val privHex = sha256Hex("ZION_P2P_V1:$norm")
        val pubHex = privToPubHex(privHex)
        val tag = pubHex.take(4).uppercase()
        val isFounder = sha256Hex("ZION_FOUNDER_CHECK:$norm") == FOUNDER_NEO_SEED_HASH
        val pretty = pubHex.take(16).uppercase().chunked(4).joinToString("·")
        return ZionIdentity(norm, privHex, pubHex, tag, pretty, isFounder)
    }

    fun signSchnorr(msg32: ByteArray, privHex: String): String {
        val d0 = BigInteger(privHex, 16)
        val pPt = pointMul(d0) ?: error("Invalid privkey")
        val d = if (!pPt.y.testBit(0)) d0 else N.subtract(d0)
        val px = bigTo32(pPt.x)
        val aux = ByteArray(32).also { rng.nextBytes(it) }
        val t = bytesToBig(bigTo32(d)).xor(bytesToBig(taggedHash("BIP0340/aux", aux)))
        val randIn = ByteArray(96)
        System.arraycopy(bigTo32(t), 0, randIn, 0, 32)
        System.arraycopy(px, 0, randIn, 32, 32)
        System.arraycopy(msg32, 0, randIn, 64, 32)
        val k0 = bytesToBig(taggedHash("BIP0340/nonce", randIn)).mod(N)
        val rPt = pointMul(k0) ?: error("Nonce error")
        val k = if (!rPt.y.testBit(0)) k0 else N.subtract(k0)
        val rx = bigTo32(rPt.x)
        val chIn = ByteArray(96)
        System.arraycopy(rx, 0, chIn, 0, 32)
        System.arraycopy(px, 0, chIn, 32, 32)
        System.arraycopy(msg32, 0, chIn, 64, 32)
        val e = bytesToBig(taggedHash("BIP0340/challenge", chIn)).mod(N)
        val s = k.add(e.multiply(d)).mod(N)
        val sig = ByteArray(64)
        System.arraycopy(rx, 0, sig, 0, 32)
        System.arraycopy(bigTo32(s), 0, sig, 32, 32)
        return bytesToHex(sig)
    }

    private fun ecdhSharedBytes(privHex: String, peerPubHex: String): ByteArray? {
        return try {
            val d0 = BigInteger(privHex, 16)
            val pPt = pointMul(d0) ?: return null
            val d = if (!pPt.y.testBit(0)) d0 else N.subtract(d0)
            val otherPt = liftX(BigInteger(peerPubHex, 16)) ?: return null
            val shared = pointMul(d, otherPt) ?: return null
            sha256(bigTo32(shared.x))
        } catch (_: Exception) {
            null
        }
    }

    fun encryptForPeer(privHex: String, peerPubHex: String, payload: JSONObject): String {
        val shared = ecdhSharedBytes(privHex, peerPubHex) ?: error("Invalid peer pubkey")
        val iv = ByteArray(12).also { rng.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(shared, "AES"), GCMParameterSpec(128, iv))
        val encrypted = cipher.doFinal(payload.toString().toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
        val cB64 = Base64.encodeToString(encrypted, Base64.NO_WRAP)
        return "ZION1:$ivB64:$cB64"
    }

    fun decryptFromPeer(privHex: String, peerPubHex: String, content: String): JSONObject? {
        if (!content.startsWith("ZION1:")) return null
        val parts = content.split(":")
        if (parts.size != 3) return null
        return try {
            val shared = ecdhSharedBytes(privHex, peerPubHex) ?: return null
            val iv = Base64.decode(parts[1], Base64.NO_WRAP)
            val enc = Base64.decode(parts[2], Base64.NO_WRAP)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(shared, "AES"), GCMParameterSpec(128, iv))
            val plain = cipher.doFinal(enc)
            JSONObject(String(plain, Charsets.UTF_8))
        } catch (_: Exception) {
            null
        }
    }

    fun buildSignedEvent(kind: Int, tags: List<List<String>>, content: String, privHex: String, pubHex: String): JSONObject {
        val createdAt = System.currentTimeMillis() / 1000L
        val tagsJson = JSONArray()
        for (tag in tags) {
            val arr = JSONArray()
            for (v in tag) arr.put(v)
            tagsJson.put(arr)
        }
        val ser = JSONArray()
            .put(0)
            .put(pubHex)
            .put(createdAt)
            .put(kind)
            .put(tagsJson)
            .put(content)
            .toString()
        val idBytes = sha256(ser.toByteArray(Charsets.UTF_8))
        val idHex = bytesToHex(idBytes)
        val sig = signSchnorr(idBytes, privHex)
        return JSONObject()
            .put("id", idHex)
            .put("pubkey", pubHex)
            .put("created_at", createdAt)
            .put("kind", kind)
            .put("tags", tagsJson)
            .put("content", content)
            .put("sig", sig)
    }

    fun buildInviteCode(nick: String, pubHex: String): String {
        val obj = JSONObject().put("n", nick).put("p", pubHex)
        val b64 = Base64.encodeToString(obj.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "zion://add/$b64"
    }

    fun parseInviteCode(code: String): Pair<String, String>? {
        return try {
            val raw = code.trim().removePrefix("zion://add/")
            val json = JSONObject(String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8))
            val n = json.optString("n", "@peer")
            val p = json.optString("p", "")
            if (p.length == 64) Pair(n, p.lowercase()) else null
        } catch (_: Exception) {
            null
        }
    }
}
