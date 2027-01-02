package com.rockomnadzor.semaxvpn

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.util.Base64
import java.util.zip.Inflater

/** Сервер: имя и готовое описание прокси для mihomo. */
class Server(val id: String, var name: String, val proxy: JSONObject, val source: String = "") {
    val kind: String
        get() = when (proxy.optString("type")) {
            "vless" -> if (proxy.has("reality-opts")) "VLESS Reality" else "VLESS"
            "trojan" -> "Trojan"
            "hysteria2" -> "Hysteria 2"
            "wireguard" -> if (proxy.has("amnezia-wg-option")) "AmneziaWG" else "WireGuard"
            else -> proxy.optString("type")
        }
    val address get() = "${proxy.optString("server")}:${proxy.opt("port")}"
}

/** Разбор ссылок, конфигов AmneziaWG и подписок. Без Android, чтобы проверялось тестами. */
object Links {
    class Parsed(val name: String, val proxy: JSONObject)

    /** Всё, что удалось найти в тексте: ссылки построчно, конфиг .conf, ключ vpn:// или подписка в base64. */
    fun parse(input: String): List<Parsed> {
        val text = input.trim().removePrefix("\uFEFF")
        if (text.isEmpty()) return emptyList()
        if (text.contains("[Interface]", true)) return listOfNotNull(runCatching { conf(text) }.getOrNull())
        if (!text.contains("://")) {
            val decoded = base64(text) ?: return emptyList()
            return if (decoded.contains("://") || decoded.contains("[Interface]")) parse(decoded) else emptyList()
        }
        return text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.mapNotNull { line ->
            runCatching {
                when (line.substringBefore("://").lowercase()) {
                    "vless" -> vless(Url(line))
                    "trojan" -> trojan(Url(line))
                    "hysteria2", "hy2" -> hysteria(Url(line))
                    "vpn" -> amnezia(line)
                    else -> null
                }
            }.getOrNull()
        }.toList()
    }

    private fun base64(value: String): String? = runCatching {
        val clean = value.filterNot { it.isWhitespace() }.replace('-', '+').replace('_', '/').trimEnd('=')
        String(Base64.getDecoder().decode(clean), Charsets.UTF_8)
    }.getOrNull()

    private fun decode(value: String) = URLDecoder.decode(value.replace("+", "%2B"), "UTF-8")

    class Url(link: String) {
        val name: String
        val user: String
        val host: String
        val ports: String
        val query: Map<String, String>

        init {
            var rest = link.substringAfter("://")
            name = if ('#' in rest) decode(rest.substringAfter('#')).trim() else ""
            rest = rest.substringBefore('#')
            query = rest.substringAfter('?', "").split('&').filter { '=' in it }
                .associate { it.substringBefore('=') to decode(it.substringAfter('=')) }
            rest = rest.substringBefore('?').trimEnd('/')
            user = decode(rest.substringBeforeLast('@', ""))
            val address = rest.substringAfterLast('@')
            if (address.startsWith("[")) {
                host = address.substring(1, address.indexOf(']'))
                ports = address.substringAfter("]:", "443")
            } else {
                host = address.substringBeforeLast(':', address)
                ports = address.substringAfterLast(':', "443")
            }
            require(host.isNotEmpty())
        }

        val port get() = ports.substringBefore(',').substringBefore('-').toInt()
        operator fun get(key: String) = query[key]?.takeIf { it.isNotEmpty() }
    }

    private fun base(url: Url, type: String) = JSONObject()
        .put("type", type).put("server", url.host).put("port", url.port).put("udp", true)

    private fun alpn(value: String) = JSONArray(value.split(',').map { it.trim() })

    private fun truth(value: String?) = value == "1" || value == "true"

    /** Транспорт и TLS общие для VLESS и Trojan. */
    private fun transport(url: Url, proxy: JSONObject) {
        url["alpn"]?.let { proxy.put("alpn", alpn(it)) }
        if (truth(url["allowInsecure"]) || truth(url["insecure"])) proxy.put("skip-cert-verify", true)
        if (url["security"] == "reality") {
            val reality = JSONObject().put("public-key", url["pbk"]!!)
            url["sid"]?.let { reality.put("short-id", it) }
            proxy.put("reality-opts", reality).put("client-fingerprint", url["fp"] ?: "chrome")
        } else {
            url["fp"]?.let { proxy.put("client-fingerprint", it) }
        }
        when (val type = url["type"] ?: "tcp") {
            "tcp", "raw" -> {}
            "ws", "httpupgrade" -> {
                val options = JSONObject().put("path", url["path"] ?: "/")
                url["host"]?.let { options.put("headers", JSONObject().put("Host", it)) }
                if (type == "httpupgrade") options.put("v2ray-http-upgrade", true)
                proxy.put("network", "ws").put("ws-opts", options)
            }
            "grpc" -> proxy.put("network", "grpc")
                .put("grpc-opts", JSONObject().put("grpc-service-name", url["serviceName"] ?: ""))
            "xhttp" -> {
                val options = JSONObject().put("path", url["path"] ?: "/")
                url["host"]?.let { options.put("host", it) }
                url["mode"]?.let { options.put("mode", it) }
                proxy.put("network", "xhttp").put("xhttp-opts", options)
            }
            else -> error("транспорт $type не поддерживается")
        }
    }

    private fun vless(url: Url): Parsed {
        val proxy = base(url, "vless").put("uuid", url.user)
        val security = url["security"]
        if (security == "tls" || security == "reality") proxy.put("tls", true)
        url["sni"]?.let { proxy.put("servername", it) }
        url["flow"]?.let { proxy.put("flow", it) }
        url["encryption"]?.takeIf { it != "none" }?.let { proxy.put("encryption", it) }
        transport(url, proxy)
        return Parsed(url.name.ifEmpty { url.host }, proxy)
    }

    private fun trojan(url: Url): Parsed {
        val proxy = base(url, "trojan").put("password", url.user)
        (url["sni"] ?: url["peer"])?.let { proxy.put("sni", it) }
        transport(url, proxy)
        return Parsed(url.name.ifEmpty { url.host }, proxy)
    }

    private fun hysteria(url: Url): Parsed {
        val proxy = base(url, "hysteria2").put("password", url.user)
        val range = url["mport"] ?: url.ports.takeIf { ',' in it || '-' in it }
        range?.let { proxy.put("ports", it) }
        url["sni"]?.let { proxy.put("sni", it) }
        if (truth(url["insecure"])) proxy.put("skip-cert-verify", true)
        url["obfs"]?.takeIf { it != "none" }?.let {
            proxy.put("obfs", it).put("obfs-password", url["obfs-password"] ?: "")
        }
        url["pinSHA256"]?.let { proxy.put("fingerprint", it) }
        url["alpn"]?.let { proxy.put("alpn", alpn(it)) }
        return Parsed(url.name.ifEmpty { url.host }, proxy)
    }

    /** Файл .conf от WireGuard или AmneziaWG. */
    fun conf(text: String): Parsed {
        val own = HashMap<String, String>()
        val peer = HashMap<String, String>()
        var target = own
        var name = ""
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            if (line.startsWith("#")) {
                val comment = line.drop(1).trim()
                if (comment.startsWith("Name", true) && '=' in comment) name = comment.substringAfter('=').trim()
                continue
            }
            if (line.equals("[Peer]", true)) {
                if (peer.isNotEmpty()) break
                target = peer
            } else if (line.equals("[Interface]", true)) {
                target = own
            } else if ('=' in line) {
                target[line.substringBefore('=').trim().lowercase()] = line.substringAfter('=').trim()
            }
        }
        val endpoint = peer["endpoint"]!!
        val host = endpoint.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
        val list = { value: String -> value.split(',').map { it.trim() }.filter { it.isNotEmpty() } }
        val proxy = JSONObject().put("type", "wireguard").put("server", host)
            .put("port", endpoint.substringAfterLast(':').toInt()).put("udp", true)
            .put("private-key", own["privatekey"]!!).put("public-key", peer["publickey"]!!)
        val addresses = list(own["address"]!!)
        addresses.firstOrNull { ':' !in it }?.let { proxy.put("ip", it) }
        addresses.firstOrNull { ':' in it }?.let { proxy.put("ipv6", it) }
        peer["presharedkey"]?.let { proxy.put("pre-shared-key", it) }
        proxy.put("allowed-ips", JSONArray(list(peer["allowedips"] ?: "0.0.0.0/0, ::/0")))
        own["mtu"]?.toIntOrNull()?.let { proxy.put("mtu", it) }
        peer["persistentkeepalive"]?.toIntOrNull()?.let { proxy.put("persistent-keepalive", it) }
        // в списке DNS бывают поисковые домены — берём только адреса
        val dns = list(own["dns"] ?: "").filter { it.matches(Regex("[0-9.]+|[0-9a-fA-F:]+")) }
        if (dns.isNotEmpty()) proxy.put("remote-dns-resolve", true).put("dns", JSONArray(dns))

        val amnezia = JSONObject()
        for (key in listOf("jc", "jmin", "jmax", "s1", "s2", "s3", "s4", "itime")) {
            own[key]?.toLongOrNull()?.let { amnezia.put(key, it) }
        }
        for (key in listOf("h1", "h2", "h3", "h4", "i1", "i2", "i3", "i4", "i5", "j1", "j2", "j3")) {
            own[key]?.takeIf { it.isNotEmpty() }?.let { amnezia.put(key, it) }
        }
        if (amnezia.length() > 0) proxy.put("amnezia-wg-option", amnezia)
        return Parsed(name.ifEmpty { host }, proxy)
    }

    /** Ключ приложения AmneziaVPN: base64 от сжатого JSON, внутри которого лежит обычный .conf. */
    private fun amnezia(link: String): Parsed {
        val clean = link.substringAfter("://").trim().replace('-', '+').replace('_', '/').trimEnd('=')
        val bytes = Base64.getDecoder().decode(clean)
        val json = if (bytes.isNotEmpty() && bytes[0] == '{'.code.toByte()) String(bytes) else {
            // qCompress: четыре байта длины и поток zlib
            val inflater = Inflater()
            inflater.setInput(bytes, 4, bytes.size - 4)
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (!inflater.finished() && out.size() < 1_000_000) {
                val size = inflater.inflate(buffer)
                if (size == 0) break
                out.write(buffer, 0, size)
            }
            inflater.end()
            out.toString("UTF-8")
        }
        val root = JSONObject(json)
        val containers = root.getJSONArray("containers")
        for (i in 0 until containers.length()) {
            val container = containers.getJSONObject(i)
            val part = container.optJSONObject("awg") ?: container.optJSONObject("wireguard") ?: continue
            var config = JSONObject(part.getString("last_config")).getString("config")
            config = config.replace("\$PRIMARY_DNS", root.optString("dns1", "1.1.1.1"))
                .replace("\$SECONDARY_DNS", root.optString("dns2", "1.0.0.1"))
            val parsed = conf(config)
            return Parsed(root.optString("description").ifEmpty { parsed.name }, parsed.proxy)
        }
        error("в ключе нет настроек AmneziaWG")
    }

    /** Конфиг ядра: весь трафик туннеля идёт в выбранный сервер. */
    fun config(server: JSONObject, fd: Int, directRu: Boolean): String {
        val proxy = JSONObject(server.toString()).put("name", "PROXY")
        val rules = mutableListOf<String>()
        for (net in listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8", "169.254.0.0/16")) {
            rules += "IP-CIDR,$net,DIRECT,no-resolve"
        }
        if (directRu) {
            for (zone in listOf("ru", "su", "xn--p1ai", "vk.com", "userapi.com", "yandex.net", "yastatic.net")) {
                rules += "DOMAIN-SUFFIX,$zone,DIRECT"
            }
        }
        rules += "MATCH,PROXY"
        val tun = JSONObject().put("enable", true).put("stack", "gvisor").put("file-descriptor", fd)
            .put("auto-route", false).put("auto-detect-interface", false).put("mtu", 1500)
            .put("inet6-address", JSONArray().put("fdfe:dcba:9876::1/126"))
            .put("dns-hijack", JSONArray().put("any:53").put("tcp://any:53"))
        val dns = JSONObject().put("enable", true).put("ipv6", false).put("enhanced-mode", "fake-ip")
            .put("fake-ip-range", "198.18.0.1/16")
            .put("default-nameserver", JSONArray().put("77.88.8.8").put("8.8.8.8"))
            .put("proxy-server-nameserver", JSONArray().put("77.88.8.8").put("8.8.8.8"))
            .put("nameserver", JSONArray().put("https://1.1.1.1/dns-query#PROXY").put("https://8.8.8.8/dns-query#PROXY"))
            .put("direct-nameserver", JSONArray().put("77.88.8.8"))
        return JSONObject().put("mode", "rule").put("log-level", "warning").put("ipv6", true)
            .put("find-process-mode", "off")
            .put("profile", JSONObject().put("store-selected", false).put("store-fake-ip", false))
            .put("tun", tun).put("dns", dns)
            .put("proxies", JSONArray().put(proxy))
            .put("rules", JSONArray(rules))
            .toString()
    }
}
