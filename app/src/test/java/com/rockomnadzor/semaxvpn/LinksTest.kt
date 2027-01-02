package com.rockomnadzor.semaxvpn

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class LinksTest {
    private val reality = "vless://11111111-2222-3333-4444-555555555555@example.com:443?security=reality" +
        "&pbk=KEY&sid=ab&sni=www.microsoft.com&flow=xtls-rprx-vision&type=tcp#%D0%9C%D0%BE%D0%B9"

    @Test fun vlessReality() {
        val server = Links.parse(reality).single()
        assertEquals("Мой", server.name)
        assertEquals("KEY", server.proxy.getJSONObject("reality-opts").getString("public-key"))
        assertEquals("chrome", server.proxy.getString("client-fingerprint"))
        assertEquals("xtls-rprx-vision", server.proxy.getString("flow"))
        assertTrue(server.proxy.getBoolean("tls"))
    }

    @Test fun hysteriaWithPortRange() {
        val proxy = Links.parse("hy2://pa%2Bss@[2001:db8::1]:443,20000-30000/?obfs=salamander&obfs-password=x#h").single().proxy
        assertEquals("2001:db8::1", proxy.getString("server"))
        assertEquals(443, proxy.getInt("port"))
        assertEquals("443,20000-30000", proxy.getString("ports"))
        assertEquals("pa+ss", proxy.getString("password"))
        assertEquals("salamander", proxy.getString("obfs"))
    }

    @Test fun trojanInBase64Subscription() {
        val body = Base64.getEncoder().encodeToString("trojan://secret@host.tld:8443?sni=a.b#T\n$reality".toByteArray())
        val found = Links.parse(body)
        assertEquals(2, found.size)
        assertEquals("trojan", found[0].proxy.getString("type"))
    }

    @Test fun amneziaConfig() {
        val proxy = Links.parse(
            """
            [Interface]
            PrivateKey = AAA=
            Address = 10.8.1.2/32
            DNS = 1.1.1.1, 1.0.0.1
            Jc = 4
            H1 = 123456
            I1 = <b 0xc00000>
            [Peer]
            PublicKey = BBB=
            PresharedKey = CCC=
            AllowedIPs = 0.0.0.0/0, ::/0
            Endpoint = 1.2.3.4:51820
            """.trimIndent(),
        ).single().proxy
        assertEquals("AAA=", proxy.getString("private-key"))
        assertEquals(51820, proxy.getInt("port"))
        val options = proxy.getJSONObject("amnezia-wg-option")
        assertEquals(4, options.getInt("jc"))
        assertEquals("123456", options.getString("h1"))
        assertEquals("<b 0xc00000>", options.getString("i1"))
    }

    @Test fun configSendsEverythingToTheServer() {
        val config = JSONObject(Links.config(Links.parse(reality).single().proxy, 42, true))
        assertEquals(42, config.getJSONObject("tun").getInt("file-descriptor"))
        assertEquals("PROXY", config.getJSONArray("proxies").getJSONObject(0).getString("name"))
        val rules = config.getJSONArray("rules")
        assertEquals("MATCH,PROXY", rules.getString(rules.length() - 1))
    }

    /** Образцы для проверки ядром: их читает core/core_test.go. */
    @Test fun samplesForTheCore() {
        val dir = java.io.File("build/samples").apply { mkdirs() }
        val id = "11111111-2222-3333-4444-555555555555"
        val links = mapOf(
            "vless" to "vless://$id@127.0.0.1:20001?security=reality&pbk=YdpcEqtLz8t_hqYpRpnYDr0PIriHdg93TKzWdJaKRis&sid=abcd&sni=www.microsoft.com&flow=xtls-rprx-vision&type=tcp",
            "trojan" to "trojan://secret@127.0.0.1:20002?sni=test.local&allowInsecure=1",
            "hysteria2" to "hy2://secret@127.0.0.1:20003?sni=test.local&insecure=1&obfs=salamander&obfs-password=mask",
        )
        for ((name, link) in links) {
            val proxy = Links.parse(link).single().proxy
            java.io.File(dir, "ping-$name.json").writeText(JSONObject(proxy.toString()).put("name", name).toString())
            java.io.File(dir, "config-$name.json").writeText(Links.config(proxy, 3, true))
        }
        val awg = Links.parse(
            "[Interface]\nPrivateKey = kO42CtPWfULggtIYXEfvGy2zSaNFRrnm50XmiNNYk2E=\nAddress = 10.8.1.2/32\nDNS = 1.1.1.1\nJc = 4\nJmin = 40\nJmax = 70\n" +
                "S1 = 50\nS2 = 100\nH1 = 11\nH2 = 22\nH3 = 33\nH4 = 44\n" +
                "[Peer]\nPublicKey = ZcYxcnLvgpsfaBu+MRE7PR0UPguRWfZy9Zukg4p4+gs=\nAllowedIPs = 0.0.0.0/0\nEndpoint = 1.2.3.4:51820\nPersistentKeepalive = 25",
        ).single().proxy
        java.io.File(dir, "config-awg.json").writeText(Links.config(awg, 3, false))
    }

    private fun outbound(protocol: String, settings: String, stream: String) =
        """{"protocol":"$protocol","tag":"proxy","settings":$settings,"streamSettings":$stream}"""

    /** Ответ панели клиентам Happ и Incy; те же серверы, что у тестовых ссылок. */
    @Test fun xrayJsonSubscription() {
        val id = "11111111-2222-3333-4444-555555555555"
        val reality = samples("vless").getJSONObject("reality-opts").getString("public-key")
        val vless = outbound("vless",
            """{"vnext":[{"address":"127.0.0.1","port":20001,"users":[{"id":"$id","flow":"xtls-rprx-vision","encryption":"none"}]}]}""",
            """{"network":"raw","security":"reality","realitySettings":{"serverName":"www.microsoft.com","publicKey":"$reality","shortId":"abcd","fingerprint":"chrome"}}""")
        val hysteria = outbound("hysteria", """{"version":2,"address":"127.0.0.1","port":20003}""",
            """{"network":"hysteria","security":"tls","tlsSettings":{"serverName":"test.local","allowInsecure":true},"hysteriaSettings":{"version":2,"auth":"secret"},"finalmask":{"udp":[{"type":"salamander","settings":{"password":"mask"}}]}}""")
        val direct = """{"protocol":"freedom","tag":"direct"}"""
        val found = Links.parse(
            """[{"remarks":"Xray","dns":{"servers":["https://1.1.1.1/dns-query"]},"outbounds":[$vless,$direct]},
                {"remarks":"Hy","outbounds":[$hysteria,$direct]}]""",
        )
        assertEquals(listOf("Xray", "Hy"), found.map { it.name })
        assertEquals("mask", found[1].proxy.getString("obfs-password"))
        val dir = java.io.File("build/samples").apply { mkdirs() }
        java.io.File(dir, "ping-xray-vless.json").writeText(found[0].proxy.put("name", "xv").toString())
        java.io.File(dir, "ping-xray-hysteria2.json").writeText(found[1].proxy.put("name", "xh").toString())
    }

    private fun samples(name: String): JSONObject {
        samplesForTheCore()
        return JSONObject(java.io.File("build/samples/ping-$name.json").readText())
    }

    @Test fun userAgents() {
        assertTrue(Agent.userAgent("happ", "", "seed").startsWith("Happ/4.7.1/Android/"))
        assertTrue(Agent.userAgent("incy", "", "seed").startsWith("INCY/"))
        assertEquals("ab", Agent.userAgent("custom", "a\r\nb", "seed"))
        assertEquals(16, Agent.hwid("happ", "seed").length)
        assertEquals(36, Agent.hwid("incy", "seed").length)
        assertEquals(Agent.hwid("happ", "seed"), Agent.hwid("happ", "seed"))
    }

    @Test fun rubbishIsIgnored() {
        assertTrue(Links.parse("hello").isEmpty())
        assertTrue(Links.parse("vless://broken").size <= 1)
    }
}
