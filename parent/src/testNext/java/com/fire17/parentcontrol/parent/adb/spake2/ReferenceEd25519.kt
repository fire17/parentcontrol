// Copyright 2026 The spake2-boringssl Authors
// SPDX-License-Identifier: Apache-2.0
//
// VENDORED (parentcontrol, b-watchinstall 2026-12-13) from https://github.com/dinbtechit/spake2-boringssl
// at commit ab47412de612e583d38ad97e90979338b81041df (src/test/kotlin/io/github/dinbtechit/spake2/ReferenceEd25519.kt). Changes: the package line only.
//
// Edwards25519 arithmetic for SPAKE2, following the curve operations used by
// BoringSSL's crypto/curve25519 (Copyright 2016 The BoringSSL Authors,
// Apache-2.0). See NOTICE.
//
// This first version uses java.math.BigInteger. It is correct and easy to
// review, but NOT constant-time; see README ("Security").

package com.fire17.parentcontrol.parent.adb.spake2

import java.math.BigInteger

/** Arithmetic on the Edwards curve -x^2 + y^2 = 1 + d*x^2*y^2 over GF(2^255 - 19). */
/** Straightforward BigInteger arithmetic, kept as a test reference for the constant-time code. */
internal object Ed25519 {
    val P: BigInteger = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))

    /** Order of the prime-order subgroup: 2^252 + 27742317777372353535851937790883648493. */
    val L: BigInteger = BigInteger.ONE.shiftLeft(252).add(BigInteger("27742317777372353535851937790883648493"))

    private val D: BigInteger = BigInteger.valueOf(-121665).mod(P)
        .multiply(BigInteger.valueOf(121666).modInverse(P)).mod(P)
    private val D2: BigInteger = D.shiftLeft(1).mod(P)

    /** sqrt(-1) mod p = 2^((p-1)/4). */
    private val SQRT_M1: BigInteger = BigInteger.TWO.modPow(P.subtract(BigInteger.ONE).shiftRight(2), P)

    /** A point in extended coordinates (X:Y:Z:T), x = X/Z, y = Y/Z, x*y = T/Z. */
    class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

    /** The standard base point B (y = 4/5, x positive/even). */
    val BASE: Point = decode(
        hex("5866666666666666666666666666666666666666666666666666666666666666")
    ) ?: error("base point")

    private fun affine(x: BigInteger, y: BigInteger) = Point(x, y, BigInteger.ONE, x.multiply(y).mod(P))

    /** Unified addition for a = -1 twisted Edwards curves (add-2008-hwcd-3). */
    fun add(p: Point, q: Point): Point {
        val a = p.y.subtract(p.x).multiply(q.y.subtract(q.x)).mod(P)
        val b = p.y.add(p.x).multiply(q.y.add(q.x)).mod(P)
        val c = p.t.multiply(D2).multiply(q.t).mod(P)
        val d = p.z.shiftLeft(1).multiply(q.z).mod(P)
        val e = b.subtract(a)
        val f = d.subtract(c)
        val g = d.add(c)
        val h = b.add(a)
        return Point(e.multiply(f).mod(P), g.multiply(h).mod(P), f.multiply(g).mod(P), e.multiply(h).mod(P))
    }

    fun negate(p: Point) = Point(P.subtract(p.x).mod(P), p.y, p.z, P.subtract(p.t).mod(P))

    fun subtract(p: Point, q: Point) = add(p, negate(q))

    /** [k]P for a non-negative integer k (any size; scalars here are below 2^256). */
    fun multiply(p: Point, k: BigInteger): Point {
        var r = IDENTITY
        for (i in k.bitLength() - 1 downTo 0) {
            r = add(r, r)
            if (k.testBit(i)) r = add(r, p)
        }
        return r
    }

    /** 32-byte encoding: y little-endian, top bit = sign (lowest bit) of x. */
    fun encode(p: Point): ByteArray {
        val zi = p.z.modInverse(P)
        val x = p.x.multiply(zi).mod(P)
        val y = p.y.multiply(zi).mod(P)
        val out = toLittleEndian(y, 32)
        if (x.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }

    /**
     * Decodes a point like BoringSSL's x25519_ge_frombytes_vartime: recovers x
     * from y and the sign bit; returns null if no such point is on the curve.
     */
    fun decode(bytes: ByteArray): Point? {
        require(bytes.size == 32)
        val sign = (bytes[31].toInt() shr 7) and 1
        val yBytes = bytes.copyOf()
        yBytes[31] = (yBytes[31].toInt() and 0x7f).toByte()
        val y = fromLittleEndian(yBytes).mod(P)
        val yy = y.multiply(y).mod(P)
        val u = yy.subtract(BigInteger.ONE).mod(P)          // y^2 - 1
        val v = D.multiply(yy).add(BigInteger.ONE).mod(P)   // d*y^2 + 1
        // x = u * v^3 * (u * v^7)^((p-5)/8)
        val v3 = v.multiply(v).multiply(v).mod(P)
        val v7 = v3.multiply(v3).multiply(v).mod(P)
        var x = u.multiply(v3).multiply(
            u.multiply(v7).mod(P).modPow(P.subtract(BigInteger.valueOf(5)).shiftRight(3), P)
        ).mod(P)
        val vxx = v.multiply(x).multiply(x).mod(P)
        if (vxx != u) {
            if (vxx != P.subtract(u).mod(P)) return null
            x = x.multiply(SQRT_M1).mod(P)
        }
        if ((if (x.testBit(0)) 1 else 0) != sign) x = P.subtract(x).mod(P)
        return affine(x, y)
    }

    /** x25519_sc_reduce: a 64-byte little-endian integer mod L, as 32 bytes little-endian. */
    fun reduce(bytes64: ByteArray): ByteArray {
        require(bytes64.size == 64)
        return toLittleEndian(fromLittleEndian(bytes64).mod(L), 32)
    }

    fun fromLittleEndian(b: ByteArray): BigInteger = BigInteger(1, b.reversedArray())

    fun toLittleEndian(v: BigInteger, size: Int): ByteArray {
        val be = v.toByteArray()
        val out = ByteArray(size)
        // BigInteger is big-endian and may carry a leading sign byte.
        var i = 0
        var j = be.size - 1
        while (i < size && j >= 0) {
            out[i] = be[j]
            i++
            j--
        }
        return out
    }

    fun hex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
