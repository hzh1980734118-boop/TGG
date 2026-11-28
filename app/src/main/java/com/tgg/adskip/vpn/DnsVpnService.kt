package com.tgg.adskip.vpn

import android.content.Intent
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import com.tgg.adskip.data.DnsStore
import com.tgg.adskip.data.LogStore
import com.tgg.adskip.data.Prefs
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * 第三层：本地 DNS 代理。
 *
 * 只拦 DNS，不接管业务流量——tun 里只路由 10.0.0.1/32 这一个地址，
 * 系统把 DNS 指向它，其余流量完全不走 VPN。这样即使代理挂了也不影响正常上网，
 * 而且不会被系统当成全局 VPN 拉低网速。
 *
 * 命中规则 → 直接回 NXDOMAIN（域名不存在），广告域名连 IP 都拿不到；
 * 没命中 → 原样转发给上游 DNS（默认 223.5.5.5）。
 *
 * 已知绕过：系统"私人 DNS"（DoT）不开；App 硬编码 8.8.8.8 之类的也不经过这里。
 */
class DnsVpnService : VpnService() {

    companion object {
        const val ACTION_START = "com.tgg.adskip.DNS_START"
        const val ACTION_STOP = "com.tgg.adskip.DNS_STOP"

        /**
         * 接口地址与 DNS 服务器地址**必须是两个不同的 IP**。
         * 如果 DNS 服务器 == 接口地址，内核会认为那是"本机"，包在本地栈就被消化掉、
         * 根本不会进 tun —— 表现就是"一开拦截全手机没网"（v0.3.0 踩过这个坑）。
         */
        private const val VPN_ADDR = "10.111.222.1"
        private const val DNS_IP_1 = "10.111.222.2"
        private const val DNS_IP_2 = "10.111.222.3"
        private const val MTU = 1500
        private const val UPSTREAM_TIMEOUT_MS = 4000
        private const val RCODE_NXDOMAIN = 3
        private const val RCODE_SERVFAIL = 2

        /** 收到过任何 DNS 包的次数：用于判断"路由到底有没有生效" */
        @Volatile
        private var packetsSeen = 0

        @Volatile
        var running: Boolean = false
            private set
    }

    private var tun: ParcelFileDescriptor? = null
    private var outStream: FileOutputStream? = null
    private var worker: Thread? = null
    private val pool = Executors.newFixedThreadPool(4)
    private val writeLock = Any()
    private var parsedFailAt = 0L

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Prefs.init(this)
        when (intent?.action) {
            ACTION_STOP -> {
                stopVpn()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> if (!startVpn()) stopSelf()
        }
        return START_STICKY
    }

    private fun startVpn(): Boolean {
        if (running && tun != null) return true
        val builder = Builder()
            .setSession("TGG 广告域名拦截")
            .setMtu(MTU)
            .addAddress(VPN_ADDR, 32)
            .addDnsServer(DNS_IP_1)
            .addRoute(DNS_IP_1, 32)
            .addDnsServer(DNS_IP_2)
            .addRoute(DNS_IP_2, 32)
            .setBlocking(true)

        val fd = try {
            builder.establish()
        } catch (t: Throwable) {
            null
        }
        if (fd == null) {
            LogStore.warn("system", "DNS 拦截", "建立 VPN 失败：可能未授权，或被其他 VPN 占用")
            return false
        }

        tun = fd
        outStream = FileOutputStream(fd.fileDescriptor)
        running = true
        packetsSeen = 0
        Prefs.dnsEnabled = true
        LogStore.info(
            "system", "DNS 拦截",
            "已启动，接口 $VPN_ADDR / DNS $DNS_IP_1、$DNS_IP_2，规则 ${DnsRules.all().size} 条，上游 ${Prefs.dnsUpstream}"
        )

        worker = Thread({ loop(fd) }, "tgg-dns-loop").also {
            it.isDaemon = true
            it.start()
        }

        // 自保：20 秒一个 DNS 包都没收到，说明路由没生效，宁可退出也不要让用户断网
        Handler(Looper.getMainLooper()).postDelayed({
            if (running && packetsSeen == 0) {
                LogStore.warn(
                    "system", "DNS 拦截",
                    "启动 20 秒没有收到任何 DNS 查询，路由可能没生效，已自动停止以免断网"
                )
                stopVpn()
                stopSelf()
            }
        }, 20_000)
        return true
    }

    private fun loop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val buf = ByteArray(MTU)
        try {
            while (running) {
                val len = try {
                    input.read(buf)
                } catch (t: Throwable) {
                    break
                }
                if (len <= 0) continue
                handle(buf.copyOf(len))
            }
        } finally {
            running = false
        }
    }

    private fun handle(pkt: ByteArray) {
        if (pkt.size < 28) return
        packetsSeen++
        val vihl = pkt[0].toInt() and 0xFF
        if (vihl shr 4 != 4) return                      // 只处理 IPv4，IPv6 直接放行（不接管）
        val ihl = (vihl and 0x0F) * 4
        if (ihl < 20 || pkt.size < ihl + 8) return
        if ((pkt[9].toInt() and 0xFF) != 17) return      // 只处理 UDP
        if (DnsPacket.u16(pkt, ihl + 2) != 53) return    // 只处理目的端口 53

        val udpLen = DnsPacket.u16(pkt, ihl + 4)
        if (udpLen < 8) return
        val payloadEnd = minOf(pkt.size, ihl + udpLen)
        if (payloadEnd <= ihl + 8) return
        val payload = pkt.copyOfRange(ihl + 8, payloadEnd)

        val query = DnsPacket.parseQuery(payload) ?: run {
            val now = System.currentTimeMillis()
            if (now - parsedFailAt > 10_000) {
                parsedFailAt = now
                LogStore.warn("system", "DNS 拦截", "收到无法解析的 DNS 报文，已忽略")
            }
            return
        }

        val srcIp = pkt.copyOfRange(12, 16)
        val dstIp = pkt.copyOfRange(16, 20)
        val srcPort = DnsPacket.u16(pkt, ihl)

        val hit = DnsRules.match(query.qname)
        if (hit != null) {
            DnsStore.add(query.qname, hit)
            Prefs.bumpDnsBlockCount()
            writeBack(dstIp, srcIp, 53, srcPort,
                DnsPacket.buildResponse(payload, query.questionEnd, RCODE_NXDOMAIN))
            return
        }

        pool.execute {
            val resp = forward(payload, query.id)
                ?: DnsPacket.buildResponse(payload, query.questionEnd, RCODE_SERVFAIL)
            writeBack(dstIp, srcIp, 53, srcPort, resp)
        }
    }

    /** 转发给上游。返回 null 表示失败，调用方会回 SERVFAIL，避免 App 干等超时。 */
    private fun forward(query: ByteArray, id: Int): ByteArray? {
        val upstream = Prefs.dnsUpstream.ifBlank { "223.5.5.5" }
        var socket: DatagramSocket? = null
        return try {
            val addr = InetAddress.getByName(upstream)
            socket = DatagramSocket()
            protect(socket)                       // 关键：不让代理自己的查询再次进 tun
            socket.soTimeout = UPSTREAM_TIMEOUT_MS
            socket.send(DatagramPacket(query, query.size, addr, 53))

            val buf = ByteArray(1500)
            repeat(2) {
                val recv = DatagramPacket(buf, buf.size)
                socket.receive(recv)
                val respId = ((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)
                if (respId == id && recv.length >= 12) {
                    return buf.copyOf(recv.length)
                }
            }
            null
        } catch (t: Throwable) {
            null                              // 超时 / 无网 / 上游不可达
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun writeBack(
        srcIp: ByteArray, dstIp: ByteArray,
        srcPort: Int, dstPort: Int,
        payload: ByteArray
    ) {
        val pkt = DnsPacket.wrapUdp(srcIp, dstIp, srcPort, dstPort, payload)
        synchronized(writeLock) {
            runCatching { outStream?.write(pkt) }
        }
    }

    private fun stopVpn() {
        running = false
        runCatching { tun?.close() }
        tun = null
        runCatching { outStream?.close() }
        outStream = null
        runCatching { worker?.interrupt() }
        worker = null
        Prefs.dnsEnabled = false
        LogStore.info("system", "DNS 拦截", "已停止")
    }

    /** 用户在系统里断开 VPN */
    override fun onRevoke() {
        stopVpn()
        stopSelf()
    }

    override fun onDestroy() {
        stopVpn()
        runCatching { pool.shutdownNow() }
        super.onDestroy()
    }
}
