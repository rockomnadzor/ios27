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

    @Test fun rubbishIsIgnored() {
        assertTrue(Links.parse("hello").isEmpty())
        assertTrue(Links.parse("vless://broken").size <= 1)
    }
}
