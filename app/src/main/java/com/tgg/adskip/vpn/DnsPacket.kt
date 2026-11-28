package com.tgg.adskip.vpn

/**
 * 极简 DNS 报文处理：只做"读域名"和"造一个应答"，不解析记录内容。
 *
 * 为什么不引第三方库：minidns 会多带 300KB + 一整套 API，
 * 而我们只需要 question 区和一个固定格式的错误应答，手写更可控。
 */
object DnsPacket {

    data class Query(val qname: String, val questionEnd: Int, val id: Int)

    private const val HEADER = 12

    /** 解析查询报文，取第一个 question 的域名。返回 null 表示不是合法查询。 */
    fun parseQuery(dns: ByteArray): Query? {
        if (dns.size < HEADER + 5) return null
        val flags = dns[2].toInt() and 0xFF
        if (flags and 0x80 != 0) return null          // QR=1 是应答，不该进这里
        val qdCount = u16(dns, 4)
        if (qdCount < 1) return null

        val id = (dns[0].toInt() and 0xFF) shl 8 or (dns[1].toInt() and 0xFF)
        val sb = StringBuilder()
        var pos = HEADER
        var guard = 0
        while (pos < dns.size && guard++ < 64) {
            val len = dns[pos].toInt() and 0xFF
            if (len == 0) { pos++; break }
            if (len and 0xC0 == 0xC0) return null     // 压缩指针不该出现在 question 首位
            if (len > 63 || pos + 1 + len > dns.size) return null
            if (sb.isNotEmpty()) sb.append('.')
            sb.append(String(dns, pos + 1, len, Charsets.UTF_8))
            pos += len + 1
        }
        if (sb.isEmpty()) return null
        if (pos + 4 > dns.size) return null
        return Query(sb.toString().lowercase(), pos + 4, id)
    }

    /**
     * 用查询报文造一个应答：原样回 question，ANCOUNT=0。
     * rcode=3 → NXDOMAIN（域名不存在，最像"这个域名根本没有"）
     * rcode=2 → SERVFAIL（上游挂了，给客户端一个明确失败而不是干等）
     */
    fun buildResponse(query: ByteArray, questionEnd: Int, rcode: Int): ByteArray {
        val qEnd = questionEnd.coerceIn(HEADER, query.size)
        val out = ByteArray(HEADER + (qEnd - HEADER))
        // ID 沿用
        out[0] = query[0]
        out[1] = query[1]
        // QR=1, Opcode=0, AA=0, TC=0, RD=1, RA=1
        out[2] = 0x81.toByte()
        out[3] = (0x80 or (rcode and 0x0F)).toByte()
        // QDCOUNT=1，其余计数全 0
        out[5] = 1
        // 复制 question（qname + qtype + qclass）
        query.copyInto(out, HEADER, HEADER, qEnd)
        return out
    }

    /**
     * 把 DNS 载荷封成 IPv4 + UDP 包写回 tun。
     * UDP 校验和填 0 —— IPv4 下允许不校验，省一次计算也少一类 bug。
     */
    fun wrapUdp(
        srcIp: ByteArray, dstIp: ByteArray,
        srcPort: Int, dstPort: Int,
        payload: ByteArray
    ): ByteArray {
        val total = 20 + 8 + payload.size
        val out = ByteArray(total)

        out[0] = 0x45                              // IPv4, IHL=5
        put16(out, 2, total)
        put16(out, 4, 0)                           // 不分片 ID
        put16(out, 6, 0x4000)                      // DF
        out[8] = 64                                // TTL
        out[9] = 17                                // UDP
        // 校验和位置 10..11 先留 0
        System.arraycopy(srcIp, 0, out, 12, 4)
        System.arraycopy(dstIp, 0, out, 16, 4)

        put16(out, 20, srcPort)
        put16(out, 22, dstPort)
        put16(out, 24, 8 + payload.size)
        put16(out, 26, 0)                          // UDP checksum = 0
        System.arraycopy(payload, 0, out, 28, payload.size)

        put16(out, 10, ipChecksum(out, 20))
        return out
    }

    private fun ipChecksum(hdr: ByteArray, len: Int): Int {
        var sum = 0L
        var i = 0
        while (i + 1 < len) {
            sum += u16(hdr, i).toLong()
            i += 2
        }
        while (sum shr 16 != 0L) sum = (sum and 0xFFFF) + (sum shr 16)
        return (sum.inv() and 0xFFFF).toInt()
    }

    fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xFF) shl 8) or (b[off + 1].toInt() and 0xFF)

    private fun put16(b: ByteArray, off: Int, v: Int) {
        b[off] = ((v shr 8) and 0xFF).toByte()
        b[off + 1] = (v and 0xFF).toByte()
    }
}
