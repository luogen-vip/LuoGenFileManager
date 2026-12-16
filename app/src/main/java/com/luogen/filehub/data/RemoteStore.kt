package com.luogen.filehub.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Vector

/**
 * 远程存储（WebDAV / AList / FTP / FTPS / SFTP / SMB）：
 * 连接信息、文件浏览、下载/删除/新建目录，错误原因如实返回中文说明。
 */
data class RemoteEntry(
    val id: String,
    val proto: String,          // webdav / alist / ftp / ftps / sftp / smb
    val host: String,           // 可带 http(s)://；SMB 只填主机
    val port: Int,
    val user: String,
    val pass: String,
    val path: String,           // 起始目录；SMB 为 共享名/子目录
    val name: String = ""
) {
    fun display(): String = name.ifBlank { "${proto.uppercase()} · $host" }

    /** 同一台服务器的身份：协议+主机+端口+账号+起始目录，任意一项不同才算另一条 */
    fun key(): String = listOf(
        proto.lowercase(),
        host.trim().lowercase().removeSuffix("/"),
        port.toString(),
        user.trim().lowercase(),
        path.trim().ifBlank { "/" }
    ).joinToString("|")
}

data class RemoteNode(
    val name: String,
    val path: String,
    val dir: Boolean,
    val size: Long = 0,
    val modified: Long = 0
)

object RemoteStore {
    @Volatile internal var hostKeysFile: File? = null

    fun init(ctx: android.content.Context) {
        hostKeysFile = File(ctx.filesDir, "sftp_known_hosts.txt")
    }
    private const val KEY = "remote_entries_v1"

    fun load(ctx: Context): List<RemoteEntry> {
        val sp = ctx.applicationContext.getSharedPreferences("lgfm", Context.MODE_PRIVATE)
        val raw = sp.getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                RemoteEntry(
                    id = o.optString("id"),
                    proto = o.optString("proto"),
                    host = o.optString("host"),
                    port = o.optInt("port"),
                    user = o.optString("user"),
                    pass = SecretBox.decrypt(o.optString("pass")),
                    path = o.optString("path"),
                    name = o.optString("name")
                )
            }
        } catch (_: Throwable) { emptyList() }
    }

    fun save(ctx: Context, list: List<RemoteEntry>) {
        val arr = JSONArray()
        dedupe(list).forEach { e ->
            arr.put(JSONObject().apply {
                put("id", e.id); put("proto", e.proto); put("host", e.host)
                put("port", e.port); put("user", e.user); put("pass", SecretBox.encrypt(e.pass))
                put("path", e.path); put("name", e.name)
            })
        }
        ctx.applicationContext.getSharedPreferences("lgfm", Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).commit()
    }

    fun upsert(ctx: Context, e: RemoteEntry): List<RemoteEntry> {
        val cur = load(ctx).toMutableList()
        // 同一个地址（协议/主机/端口/账号/目录都相同）只留一条：
        // 再点一次“添加”也只是更新原来那条，绝不堆出两个一模一样的连接
        val sameKey = cur.filter { it.key() == e.key() }
        val keepId = if (sameKey.any { it.id == e.id }) e.id else sameKey.firstOrNull()?.id ?: e.id
        val merged = e.copy(id = keepId)
        val at = cur.indexOfFirst { it.id == keepId }
        if (at >= 0) cur[at] = merged else cur.add(0, merged)
        cur.removeAll { it.id != keepId && it.key() == merged.key() }
        save(ctx, cur)
        return cur
    }

    /** 保存时顺手把历史遗留的重复条目也并掉（同 key 只留第一条） */
    private fun dedupe(list: List<RemoteEntry>): List<RemoteEntry> {
        val seen = HashSet<String>()
        val out = ArrayList<RemoteEntry>(list.size)
        list.forEach { if (seen.add(it.key())) out.add(it) }
        return out
    }

    fun remove(ctx: Context, id: String): List<RemoteEntry> {
        val cur = load(ctx).filter { it.id != id }
        save(ctx, cur)
        return cur
    }

    /** 从地址栏字符串解析连接参数：ftp://user:pass@host:port/path */
    fun parseUrl(raw: String): RemoteEntry? {
        val s = raw.trim()
        val lower = s.lowercase()
        val proto = when {
            lower.startsWith("webdavs://") -> "webdavs"
            lower.startsWith("webdav://") -> "webdav"
            lower.startsWith("davs://") -> "webdavs"
            lower.startsWith("dav://") -> "webdav"
            lower.startsWith("ftps://") -> "ftps"
            lower.startsWith("ftp://") -> "ftp"
            lower.startsWith("sftp://") -> "sftp"
            lower.startsWith("smb://") -> "smb"
            lower.startsWith("alist://") -> "alist"
            else -> return null
        }
        val rest = s.substringAfter("://")
        val authAndHost = rest.substringBefore('/')
        val path = rest.substringAfter('/', "")
        val at = authAndHost.lastIndexOf('@')
        var user = ""; var pass = ""
        val hostPart: String
        if (at >= 0) {
            hostPart = authAndHost.substring(at + 1)
            val ua = authAndHost.substring(0, at)
            user = URLDecoder.decode(ua.substringBefore(':'), "UTF-8")
            pass = URLDecoder.decode(ua.substringAfter(':', ""), "UTF-8")
        } else hostPart = authAndHost
        var host = hostPart
        var port = 0
        if (host.contains(':') && !host.startsWith("[")) {
            port = host.substringAfterLast(':').toIntOrNull() ?: 0
            if (port > 0) host = host.substringBeforeLast(':')
        }
        if (host.isBlank()) return null
        val defPort = when (proto) {
            "ftp" -> 21; "ftps" -> 21; "sftp" -> 22; "smb" -> 445
            "webdav", "alist", "webdavs" -> if (proto == "webdavs" || lower.contains("https")) 443 else 80
            else -> 0
        }
        val protoOut = proto
        // davs/webdavs 必须保留加密标记；以前改回 webdav 后 baseUrl 拼成 http://，对 HTTPS 服务器必然失败
        return RemoteEntry(
            id = "u" + System.currentTimeMillis(),
            proto = protoOut,
            host = host,
            port = if (port > 0) port else defPort,
            user = user,
            pass = pass,
            path = if (path.isBlank()) "/" else "/" + path.trimStart('/')
        )
    }
}

/** 统一的远程文件系统接口 */
interface RemoteFs {
    fun list(folder: String): List<RemoteNode>
    fun download(node: RemoteNode, out: File)
    fun upload(file: File, folder: String)
    fun delete(node: RemoteNode)
    /** 重命名：只改名、不移动位置；服务器不支持/没权限会抛真实原因 */
    fun rename(node: RemoteNode, newName: String)
    fun mkdir(folder: String)
    fun close()
}

object RemoteHub {

    /**
     * 先把主机解析成具体地址，再用 4 秒短超时逐个试连，IPv4 优先。
     * 安卓上 Socket.connect(host, port) 只用解析结果里的第一个地址；
     * 若第一个是 IPv6 而当前网络没有 IPv6（多数 4G/热点），就会一直卡到超时。
     */
    fun reachableAddress(host: String, port: Int): java.net.InetAddress {
        val addrs = try {
            java.net.InetAddress.getAllByName(host)
        } catch (t: Throwable) {
            throw RuntimeException("找不到主机 $host（域名解析失败），检查地址是否输错")
        }
        if (addrs.isEmpty()) throw RuntimeException("找不到主机 $host（域名解析失败）")
        val v4 = addrs.filterIsInstance<java.net.Inet4Address>().take(2)
        val v6 = addrs.filterIsInstance<java.net.Inet6Address>().take(1)
        val tried = ArrayList<String>()
        var last: Throwable? = null
        for (a in v4 + v6) {
            tried.add(a.hostAddress ?: "")
            try {
                java.net.Socket().use { sk -> sk.connect(java.net.InetSocketAddress(a, port), 4000) }
                return a
            } catch (t: Throwable) { last = t }
        }
        throw RuntimeException("连不上 $host:$port（试过 ${tried.joinToString("/")}），端口被屏蔽或服务器已停用", last)
    }

    /**
     * 硬超时执行一段阻塞 IO：扔到独立线程，用 Future.get(ms) 等，
     * 到点一定抛超时、一定返回，不依赖协程取消（取消打不断阻塞中的 socket）。
     */
    fun <T> blockingTimeout(ms: Long, block: () -> T): T {
        val task = java.util.concurrent.FutureTask(block)
        val th = Thread(task, "remote-io")
        th.isDaemon = true
        th.start()
        return try {
            task.get(ms, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (e: java.util.concurrent.TimeoutException) {
            // 超时后必须打断那条阻塞的 socket，否则线程和连接一直挂着：
            // 反复重试会堆出一堆“假死”连接，服务器那头也会把会话占满
            try { task.cancel(true) } catch (_: Throwable) {}
            try { th.interrupt() } catch (_: Throwable) {}
            throw RuntimeException("timeout 等待 ${ms / 1000} 秒没有响应")
        } catch (e: java.util.concurrent.ExecutionException) {
            throw (e.cause ?: e)
        }
    }

    fun explain(t: Throwable, e: RemoteEntry): String {
        var cur: Throwable? = t
        var depth = 0
        // 有的库把真实原因包在 cause 里，往下钻两层再判断
        while (cur?.cause != null && cur.cause !== cur && depth < 2) { cur = cur.cause; depth++ }
        val real = cur ?: t
        val m = ((t.message ?: "") + " " + (real.message ?: "")).lowercase()
        val cls = real.javaClass.simpleName.lowercase()
        return when {
            real is java.net.UnknownHostException || m.contains("unknown host") || m.contains("unable to resolve") ||
                m.contains("host is unresolved") || m.contains("no address associated") ->
                "找不到主机 ${e.host}（域名解析失败）：检查地址有没有拼错，或换个网络（部分网络会拦 DNS）"
            real is java.net.NoRouteToHostException || m.contains("no route to host") || m.contains("network is unreachable") ->
                "网络不通：到 ${e.host}:${e.port} 没有路由（检查网络、代理或 VPN）"
            real is java.net.SocketTimeoutException || m.contains("timed out") || m.contains("timeout") || m.contains("超时") ->
                "连接超时：${e.host}:${e.port} 没有响应（端口不通、被防火墙挡，或服务器太慢）"
            real is java.net.ConnectException && (m.contains("refused") || m.contains("拒绝")) ->
                "对方端口没开：${e.host}:${e.port} 拒绝连接（服务没启动，或端口填错了）"
            real is java.net.ConnectException ->
                "连不上 ${e.host}:${e.port}（网络或服务器不接受连接）"
            m.contains("broken pipe") || m.contains("socket closed") || m.contains("connection closed") ||
                m.contains("connection reset") || m.contains("connection shutdown") || m.contains("eof") ||
                cls.contains("eofexception") ->
                "连接被服务器断开了（切后台、跳系统选择器或空闲超时都会这样），已自动重连，请再点一次"
            real is javax.net.ssl.SSLException || m.contains("ssl") || m.contains("tls") ||
                m.contains("handshake") || m.contains("certificate") ->
                "加密握手失败：证书不被信任，或这个端口其实不是加密端口（FTPS 显式加密走 21，隐式走 990；HTTPS 是 443）"
            m.contains("status_logon_failure") || m.contains("status_wrong_password") ->
                "账号或密码不对（SMB 返回登录失败），也可能是共享名写错"
            m.contains("status_access_denied") -> "没有权限：这个共享/目录不让你访问或写入"
            m.contains("status_bad_network_name") -> "SMB 共享名不存在，检查“共享名/子目录”那一栏"
            m.contains("status_object_name_not_found") || m.contains("status_object_path_not_found") ->
                "SMB 路径不存在：检查共享名和子目录"
            m.contains("status_not_supported") -> "SMB 服务器不支持这个操作（可能只读或版本不兼容）"
            m.contains("auth") || m.contains("login") || m.contains("password") || m.contains("530") || m.contains("401") ||
                m.contains("not logged in") ->
                "账号或密码不对，服务器拒绝了登录（匿名服务器请勾“匿名登录”）"
            m.contains("403") || m.contains("forbidden") -> "登录成功，但这个目录没有权限（服务器禁止访问/写入）"
            m.contains("404") -> "路径不存在，检查一下起始目录或文件名"
            m.contains("405") || m.contains("not allowed") ->
                "服务器不支持这个操作（WebDAV 的 PROPFIND 被拒）：这个地址可能不是 WebDAV 服务"
            m.contains("507") || m.contains("insufficient storage") -> "服务器空间不足"
            m.contains("552") || m.contains("452") || m.contains("storage allocation") -> "服务器分配存储失败（可能磁盘满或配额用完）"
            m.contains("500") || m.contains("502") || m.contains("503") || m.contains("504") ->
                "服务器内部错误/网关错误（不是你的地址问题，稍后再试或联系服务器管理员）"
            m.contains("421") || m.contains("too many") || m.contains("max connections") ->
                "服务器连接数已满（公共 FTP 常见），等一会儿再试"
            m.contains("425") || m.contains("can't open data") ->
                "服务器拒绝了数据连接（425）：公共 FTP 常限制被动端口，或防火墙挡住了"
            m.contains("550") -> "服务器拒绝该操作（550）：没权限、目录不存在，或文件正被占用"
            m.contains("553") || m.contains("permission denied") || m.contains("access denied") ||
                m.contains("not permitted") || m.contains("read-only") || m.contains("eacces") ->
                "服务器不允许写入：这个目录/账号没有上传权限（或文件只读）"
            m.contains("no such file") || m.contains("not found") || m.contains("not a directory") -> "文件/目录不存在"
            m.contains("space") -> "服务器空间不足"
            else -> "操作失败（${real.javaClass.simpleName}）：${real.message ?: t.message ?: "服务器没有给出原因"}"
        }
    }

    fun open(entry: RemoteEntry): RemoteFs = when (entry.proto) {
        "ftp" -> FtpFs(entry, secure = false)
        "ftps" -> FtpFs(entry, secure = true)
        "sftp" -> SftpFs(entry)
        "smb" -> SmbFs(entry)
        "alist" -> WebDavFs(entry.copy(proto = "webdav"), davBase = "/dav")
        else -> WebDavFs(entry)
    }

    fun defaultPort(proto: String) = when (proto) {
        "ftp" -> 21; "ftps" -> 21; "sftp" -> 22; "smb" -> 445
        "webdav", "alist" -> 80; "webdavs" -> 443; else -> 0
    }

    internal fun xmlUnescape(s: String): String {
        var v = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
        v = Regex("&#(x?)([0-9a-fA-F]+);").replace(v) { m ->
            val code = try { if (m.groupValues[1].isEmpty()) m.groupValues[2].toInt() else m.groupValues[2].toInt(16) } catch (_: Throwable) { -1 }
            if (code in 0..0x10FFFF) String(Character.toChars(code)) else m.value
        }
        return v
    }

    // ---------------- WebDAV ----------------
    private class WebDavFs(val e: RemoteEntry, val davBase: String = "") : RemoteFs {
        private fun baseUrl(): String {
            var host = e.host.trim()
            if (!host.startsWith("http://") && !host.startsWith("https://")) {
                val https = e.proto == "webdavs" || e.port == 443
                host = (if (https) "https://" else "http://") + host
            }
            var u = host.trimEnd('/')
            if (e.port > 0 && e.port != 80 && e.port != 443) {
                // 用 URI 重拼，别用字符串切分：带路径的地址会被切成 "http://http:端口"
                u = try {
                    val uri = java.net.URI(u)
                    java.net.URI(
                        uri.scheme ?: "http", null, uri.host ?: uri.authority ?: "",
                        e.port, uri.path, uri.query, uri.fragment
                    ).toString()
                } catch (_: Throwable) {
                    u
                }
            }
            u += davBase
            return u.trimEnd('/')
        }

        private fun pathUrl(path: String): String {
            val base = baseUrl()
            val clean = path.trim()
            if (clean.startsWith("http://") || clean.startsWith("https://")) return clean
            val p = if (clean.isEmpty() || clean == "/") "" else clean
            return base + "/" + p.trim('/').split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        }

        private fun conn(url: String, method: String): HttpURLConnection {
            val c = URL(url).openConnection() as HttpURLConnection
            c.requestMethod = method
            c.connectTimeout = 12000
            c.readTimeout = 20000
            c.instanceFollowRedirects = true
            if (e.user.isNotBlank()) {
                val token = android.util.Base64.encodeToString("${e.user}:${e.pass}".toByteArray(), android.util.Base64.NO_WRAP)
                c.setRequestProperty("Authorization", "Basic $token")
            }
            return c
        }

        override fun list(folder: String): List<RemoteNode> {
            val c = conn(pathUrl(folder), "PROPFIND")
            c.setRequestProperty("Depth", "1")
            c.setRequestProperty("Content-Type", "application/xml; charset=utf-8")
            c.doOutput = true
            val body = """<?xml version="1.0"?><d:propfind xmlns:d="DAV:"><d:prop><d:displayname/><d:getcontentlength/><d:getlastmodified/><d:resourcetype/></d:prop></d:propfind>"""
            c.outputStream.use { it.write(body.toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) {
                val err = c.errorStream?.bufferedReader()?.readText() ?: ""
                throw RuntimeException("HTTP $code $err")
            }
            val xml = c.inputStream.bufferedReader().readText()
            val self = pathUrl(folder).let { URLDecoder.decode(xmlUnescape(it), "UTF-8") }.trimEnd('/')
            val ns = Regex("<[^>]*response[^>]*>([\\s\\S]*?)</[^>]*response>", RegexOption.IGNORE_CASE)
            val out = ArrayList<RemoteNode>()
            ns.findAll(xml).forEach { m ->
                val block = m.groupValues[1]
                val href = Regex("<[^>]*href[^>]*>([^<]+)</[^>]*href>", RegexOption.IGNORE_CASE)
                    .find(block)?.groupValues?.get(1)?.let { URLDecoder.decode(xmlUnescape(it.trim()), "UTF-8") } ?: return@forEach
                val col = block.contains("collection", true)
                val size = Regex("<[^>]*getcontentlength[^>]*>\\s*(\\d+)", RegexOption.IGNORE_CASE)
                    .find(block)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                val lm = Regex("<[^>]*getlastmodified[^>]*>([^<]+)", RegexOption.IGNORE_CASE)
                    .find(block)?.groupValues?.get(1) ?: ""
                // 自己这一条不算子项
                val norm = href.substringBefore('?').trimEnd('/')
                val selfNorm = self.substringAfter("://").substringAfter('/', "").trim('/')
                val itemNorm = norm.substringAfter("://").substringAfter('/', "").trim('/')
                if (itemNorm == selfNorm || (selfNorm.isEmpty() && itemNorm.isEmpty())) return@forEach
                val name = norm.substringAfterLast('/').ifBlank { return@forEach }
                // 服务器给的是完整 href（含 /dav 前缀）；这里只留相对路径，
                // 否则下一层再拼 base 会变成 /dav/dav/...，点文件夹就 404
                val rel = when {
                    selfNorm.isEmpty() -> itemNorm
                    itemNorm.startsWith(selfNorm) -> itemNorm.removePrefix(selfNorm).trimStart('/')
                    else -> itemNorm
                }.ifBlank { name }
                out.add(RemoteNode(name, rel, col, size, parseDate(lm)))
            }
            return out.sortedWith(compareByDescending<RemoteNode> { it.dir }.thenBy { it.name.lowercase() })
        }

        private fun parseDate(s: String): Long = try {
            val fmt = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
            fmt.parse(s)?.time ?: 0L
        } catch (_: Throwable) { 0L }

        override fun download(node: RemoteNode, out: File) {
            val c = conn(pathUrl(node.path), "GET")
            if (c.responseCode !in 200..299) throw RuntimeException("HTTP ${c.responseCode}")
            out.parentFile?.mkdirs()
            c.inputStream.use { ins -> out.outputStream().use { ins.copyTo(it, 64 * 1024) } }
        }

        override fun upload(file: File, folder: String) {
            // pathUrl 会逐段 URL 编码（空格转 %20），这里直接给原始名，别二次编码
            val c = conn(pathUrl(folder.trimEnd('/') + "/" + file.name), "PUT")
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.outputStream.use { os -> file.inputStream().use { it.copyTo(os, 64 * 1024) } }
            if (c.responseCode !in 200..299) throw RuntimeException("HTTP ${c.responseCode}")
        }

        override fun delete(node: RemoteNode) {
            val c = conn(pathUrl(node.path), "DELETE")
            if (c.responseCode !in 200..299) throw RuntimeException("HTTP ${c.responseCode}")
        }

        override fun rename(node: RemoteNode, newName: String) {
            val parent = node.path.substringBeforeLast('/', "")
            val target = pathUrl((if (parent.isEmpty()) "" else "$parent/") + newName)
            val c = conn(pathUrl(node.path), "MOVE")
            c.setRequestProperty("Destination", target)
            // 默认不覆盖远端已有文件；界面确认同名才允许（当前统一拒绝同名重命名）
            c.setRequestProperty("Overwrite", "F")
            val code = c.responseCode
            if (code !in 200..299) throw RuntimeException("HTTP $code")
        }

        override fun mkdir(folder: String) {
            val c = conn(pathUrl(folder), "MKCOL")
            if (c.responseCode !in 200..299 && c.responseCode != 405) throw RuntimeException("HTTP ${c.responseCode}")
        }

        override fun close() {}
    }

    // ---------------- FTP / FTPS ----------------
    private class FtpFs(val e: RemoteEntry, val secure: Boolean) : RemoteFs {
        @Volatile private var ftpReady = false
        private val client: org.apache.commons.net.ftp.FTPClient by lazy {
            val port = if (e.port > 0) e.port else 21
            // 990 是隐式 FTPS（连上就是 TLS）；其余端口按显式 FTPS（AUTH TLS）处理，
            // 以前一律按显式、默认又填 990，连隐式服务器会直接握手失败
            val implicitTls = secure && port == 990
            val c = if (secure) org.apache.commons.net.ftp.FTPSClient(implicitTls) else org.apache.commons.net.ftp.FTPClient()
            c.connectTimeout = 12000
            c.defaultTimeout = 20000
            // commons-net 在 connect() 内部就按当时的 controlEncoding 创建控制通道 Reader/Writer；
            // 连接后再改对本条连接不生效，必须放到 connect 前面。
            c.controlEncoding = "UTF-8"
            c.connect(reachableAddress(e.host, port), port)
            if (secure) {
                try { (c as org.apache.commons.net.ftp.FTPSClient).execPBSZ(0L); c.execPROT("P") } catch (_: Throwable) {}
            }
            val ok = c.login(e.user.ifBlank { "anonymous" }, e.pass.ifBlank { if (e.user.isBlank()) "anonymous@" else "" })
            if (!ok) {
                // 登录失败也必须断开控制连接；否则每次输错密码都留一个 socket/线程在后台。
                try { c.logout() } catch (_: Throwable) {}
                try { c.disconnect() } catch (_: Throwable) {}
                throw RuntimeException("login failed " + c.replyString)
            }
            // 登录后再开被动模式（有些服务器在登录前改模式会被重置）
            c.enterLocalPassiveMode()
            c.setDataTimeout(20000)
            c.setBufferSize(64 * 1024)
            try { c.setFileType(org.apache.commons.net.ftp.FTP.BINARY_FILE_TYPE) } catch (_: Throwable) {}
            ftpReady = true
            c
        }

        override fun list(folder: String): List<RemoteNode> {
            val c = client
            val dir = if (folder.isBlank()) (e.path.ifBlank { "/" }) else folder
            val files: Array<org.apache.commons.net.ftp.FTPFile> = c.listFiles(dir)
                ?: throw RuntimeException("list failed ${c.replyString}")
            // 数据连接被服务器拒绝时 listFiles 会返回空数组而不是抛异常，这里补上真实原因
            if (files.isEmpty() && c.replyCode >= 400) throw RuntimeException("list failed ${c.replyCode} ${c.replyString}")
            return files.map {
                RemoteNode(
                    name = it.name, dir = it.isDirectory,
                    path = if (dir.endsWith("/")) dir + it.name else "$dir/${it.name}",
                    size = it.size, modified = it.timestamp?.timeInMillis ?: 0L
                )
            }.filter { it.name != "." && it.name != ".." }
                .sortedWith(compareByDescending<RemoteNode> { it.dir }.thenBy { it.name.lowercase() })
        }

        override fun download(node: RemoteNode, out: File) {
            out.parentFile?.mkdirs()
            out.outputStream().use { os ->
                if (!client.retrieveFile(node.path, os)) throw RuntimeException("download failed ${client.replyString}")
            }
        }

        override fun upload(file: File, folder: String) {
            val p = (if (folder.endsWith("/")) folder else "$folder/") + file.name
            file.inputStream().use { ins ->
                if (!client.storeFile(p, ins)) throw RuntimeException("upload failed ${client.replyString}")
            }
        }

        override fun delete(node: RemoteNode) {
            val ok = if (node.dir) client.removeDirectory(node.path) else client.deleteFile(node.path)
            if (!ok) throw RuntimeException("delete failed ${client.replyString}")
        }

        override fun rename(node: RemoteNode, newName: String) {
            // 顶层 /a.txt 的 parent 是空串：目标必须仍是根目录下的 /b.txt，
            // 不能拼成相对名（相对名会按当前工作目录解析，偶尔就落到别的目录）
            val parent = node.path.substringBeforeLast('/', "")
            val target = (if (parent.isEmpty()) "/" else "$parent/") + newName
            if (!client.rename(node.path, target)) throw RuntimeException("rename failed ${client.replyString}")
        }

        override fun mkdir(folder: String) {
            if (client.makeDirectory(folder)) return
            // 已存在时 makeDirectory 返回 false：以前用 changeWorkingDirectory 判存在，
            // 但会把会话的当前目录改到新目录，后面的相对路径操作全跟着跑偏
            val prev = try { client.printWorkingDirectory() } catch (_: Throwable) { null }
            val exists = try { client.changeWorkingDirectory(folder) } catch (_: Throwable) { false }
            if (prev != null) runCatching { client.changeWorkingDirectory(prev) }
            if (!exists) throw RuntimeException("mkdir failed ${client.replyString}")
        }

        override fun close() {
            // 从未连接成功时绝不能碰 lazy client：那会为了 close 而发起一次真实连接
            if (ftpReady) try { client.disconnect() } catch (_: Throwable) {}
        }
    }

    /** 首次连接记住主机指纹，之后指纹变了直接拒绝（不再无条件信任任何 SFTP 服务器） */
    private class PinnedHosts(private val file: File) : com.jcraft.jsch.HostKeyRepository {
        private fun line(host: String, b64: String) = host + " * " + b64

        override fun check(host: String?, key: ByteArray?): Int {
            if (host == null || key == null) return com.jcraft.jsch.HostKeyRepository.NOT_INCLUDED
            val b64 = android.util.Base64.encodeToString(key, android.util.Base64.NO_WRAP)
            val rows = try { file.readLines() } catch (_: Throwable) { emptyList() }
            val sameHost = rows.filter { it.startsWith(host + " ") }
            if (sameHost.isEmpty()) {
                // 首次见：记录指纹并接受（TOFU）；下次同主机换指纹就会判 CHANGED
                try { file.parentFile?.mkdirs(); file.appendText(line(host, b64) + "\n") } catch (_: Throwable) {}
                return com.jcraft.jsch.HostKeyRepository.OK
            }
            return if (sameHost.any { it.endsWith(" " + b64) }) com.jcraft.jsch.HostKeyRepository.OK
            else com.jcraft.jsch.HostKeyRepository.CHANGED
        }

        override fun add(hostkey: com.jcraft.jsch.HostKey?, ui: com.jcraft.jsch.UserInfo?) {
            if (hostkey == null) return
            try { file.parentFile?.mkdirs(); file.appendText(line(hostkey.host, hostkey.key) + "\n") } catch (_: Throwable) {}
        }

        override fun remove(host: String?, type: String?) {
            if (host == null) return
            val rows = try { file.readLines() } catch (_: Throwable) { return }
            try { AtomicWrite.text(file, rows.filterNot { it.startsWith(host + " ") }.joinToString("\n")) } catch (_: Throwable) {}
        }

        override fun remove(host: String?, type: String?, key: ByteArray?) = remove(host, type)

        override fun getKnownHostsRepositoryID(): String = file.absolutePath

        override fun getHostKey(): Array<com.jcraft.jsch.HostKey> = emptyArray()
        override fun getHostKey(host: String?, type: String?): Array<com.jcraft.jsch.HostKey> = emptyArray()
    }

    // ---------------- SFTP ----------------
    private class SftpFs(val e: RemoteEntry) : RemoteFs {
        @Volatile private var opened = false
        @Volatile private var channelReady = false
        private val session by lazy {
            val jsch = com.jcraft.jsch.JSch()
            RemoteStore.hostKeysFile?.let { jsch.hostKeyRepository = PinnedHosts(it) }
            val s = jsch.getSession(e.user, e.host, if (e.port > 0) e.port else 22)
            s.setPassword(e.pass)
            s.setConfig("StrictHostKeyChecking", if (RemoteStore.hostKeysFile != null) "yes" else "ask")
            s.setConfig("PreferredAuthentications", "password,keyboard-interactive")
            s.timeout = 20000
            s.connect(15000)
            opened = true
            s
        }
        private val ch by lazy {
            val c = session.openChannel("sftp") as com.jcraft.jsch.ChannelSftp
            c.connect(15000)
            channelReady = true
            c
        }

        override fun list(folder: String): List<RemoteNode> {
            val dir = if (folder.isBlank()) (e.path.ifBlank { "/" }) else folder
            @Suppress("UNCHECKED_CAST")
            val vec = ch.ls(dir) as Vector<com.jcraft.jsch.ChannelSftp.LsEntry>
            return vec.filter { it.filename != "." && it.filename != ".." }.map {
                val a = it.attrs
                RemoteNode(
                    name = it.filename, dir = a.isDir,
                    path = if (dir.endsWith("/")) dir + it.filename else "$dir/${it.filename}",
                    size = a.size, modified = a.mTime.toLong() * 1000L
                )
            }.sortedWith(compareByDescending<RemoteNode> { it.dir }.thenBy { it.name.lowercase() })
        }

        override fun download(node: RemoteNode, out: File) {
            out.parentFile?.mkdirs()
            // 必须关掉输出流：不关的话最后一段数据留在缓冲里，文件会是截断的
            out.outputStream().use { os -> ch.get(node.path, os) }
        }

        override fun upload(file: File, folder: String) {
            val p = (if (folder.endsWith("/")) folder else "$folder/") + file.name
            file.inputStream().use { ins -> ch.put(ins, p) }
        }

        override fun delete(node: RemoteNode) {
            if (node.dir) ch.rmdir(node.path) else ch.rm(node.path)
        }

        override fun rename(node: RemoteNode, newName: String) {
            val parent = node.path.substringBeforeLast('/', "")
            val target = (if (parent.isEmpty()) "/" else "$parent/") + newName
            ch.rename(node.path, target)
        }

        override fun mkdir(folder: String) { ch.mkdir(folder) }

        override fun close() {
            if (!opened) return
            if (channelReady) try { ch.disconnect() } catch (_: Throwable) {}
            try { session.disconnect() } catch (_: Throwable) {}
        }
    }

    // ---------------- SMB ----------------
    private class SmbFs(val e: RemoteEntry) : RemoteFs {
        private val client = com.hierynomus.smbj.SMBClient()
        private var connection: com.hierynomus.smbj.connection.Connection? = null
        private var session: com.hierynomus.smbj.session.Session? = null

        private fun session(): com.hierynomus.smbj.session.Session {
            session?.let { return it }
            val c = client.connect(e.host, if (e.port > 0) e.port else 445)
            connection = c
            val auth = if (e.user.isBlank())
                com.hierynomus.smbj.auth.AuthenticationContext.anonymous()
            else com.hierynomus.smbj.auth.AuthenticationContext(e.user, e.pass.toCharArray(), null)
            val s = c.authenticate(auth)
            session = s
            return s
        }

        // 同一个共享只连一次并复用：以前每个操作都 connectShare 且从不关闭，
        // 连续浏览/下载几十个文件就会把服务器的会话数耗光
        private val shares = HashMap<String, com.hierynomus.smbj.share.DiskShare>()

        private fun shareOf(path: String, defShare: String): com.hierynomus.smbj.share.DiskShare {
            val shareName = path.trim('/').substringBefore('/').ifBlank { defShare.trim('/').substringBefore('/') }
            shares[shareName]?.let { return it }
            val sh = session().connectShare(shareName) as com.hierynomus.smbj.share.DiskShare
            shares[shareName] = sh
            return sh
        }

        private fun subOf(path: String): String = path.trim('/').substringAfter('/', "")

        override fun list(folder: String): List<RemoteNode> {
            val full = folder.ifBlank { e.path }.trim('/')
            // SMB 需要共享名；没填就明确说清楚，别给个空列表
            if (full.isBlank()) throw RuntimeException("SMB 需要填写共享名，例如 share 或 share/子目录")
            val shareName = full.substringBefore('/')
            val sub = full.substringAfter('/', "").trim('/')
            val sh = shareOf(full, e.path)
            // 路径必须带上共享名：下载/删除/重命名都靠第一段找共享，丢了就全失败
            val prefix = shareName + "/" + (if (sub.isEmpty()) "" else "$sub/")
            return sh.list(sub).map {
                val nm = it.fileName
                RemoteNode(nm, prefix + nm, (it.fileAttributes and 0x10L) != 0L, it.endOfFile, 0)
            }.filter { it.name != "." && it.name != ".." }
                .sortedWith(compareByDescending<RemoteNode> { it.dir }.thenBy { it.name.lowercase() })
        }

        override fun download(node: RemoteNode, out: File) {
            val sh = shareOf(node.path, e.path)
            val sub = subOf(node.path)
            out.parentFile?.mkdirs()
            val f = sh.openFile(sub, java.util.EnumSet.of(com.hierynomus.msdtyp.AccessMask.GENERIC_READ),
                null, com.hierynomus.mssmb2.SMB2ShareAccess.ALL,
                com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN, null)
            try {
                f.inputStream.use { ins -> out.outputStream().use { ins.copyTo(it, 64 * 1024) } }
            } finally { try { f.close() } catch (_: Throwable) {} }
        }

        override fun upload(file: File, folder: String) {
            val sh = shareOf(folder, e.path)
            val sub = (subOf(folder).trimEnd('/') + "/" + file.name).trimStart('/')
            val f = sh.openFile(sub, java.util.EnumSet.of(com.hierynomus.msdtyp.AccessMask.GENERIC_WRITE),
                null, com.hierynomus.mssmb2.SMB2ShareAccess.ALL,
                com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OVERWRITE_IF, null)
            try {
                file.inputStream().use { ins -> f.outputStream.use { ins.copyTo(it, 64 * 1024) } }
            } finally { try { f.close() } catch (_: Throwable) {} }
        }

        override fun delete(node: RemoteNode) {
            val sh = shareOf(node.path, e.path)
            val sub = subOf(node.path)
            if (node.dir) sh.rmdir(sub, true) else sh.rm(sub)
        }

        override fun rename(node: RemoteNode, newName: String) {
            val sh = shareOf(node.path, e.path)
            val sub = subOf(node.path)
            val ent = if (node.dir)
                sh.openDirectory(sub, java.util.EnumSet.of(com.hierynomus.msdtyp.AccessMask.GENERIC_READ, com.hierynomus.msdtyp.AccessMask.DELETE),
                    null, com.hierynomus.mssmb2.SMB2ShareAccess.ALL,
                    com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN, null)
            else
                sh.openFile(sub, java.util.EnumSet.of(com.hierynomus.msdtyp.AccessMask.GENERIC_READ, com.hierynomus.msdtyp.AccessMask.DELETE),
                    null, com.hierynomus.mssmb2.SMB2ShareAccess.ALL,
                    com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN, null)
            try { ent.rename(newName, true) } finally { try { ent.close() } catch (_: Throwable) {} }
        }

        override fun mkdir(folder: String) {
            val sh = shareOf(folder, e.path)
            sh.mkdir(subOf(folder))
        }

        override fun close() {
            shares.values.forEach { try { it.close() } catch (_: Throwable) {} }
            shares.clear()
            try { connection?.close() } catch (_: Throwable) {}
        }
    }
}
