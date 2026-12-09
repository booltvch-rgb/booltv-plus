package com.bool.iptv

import android.content.Context
import android.net.Uri
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal const val TG_NATIVE = "telegram-local"
internal fun isPrivateTelegram(src: String) = src == TG_NATIVE || src == "telegram"

internal data class NativeTgCredentials(val apiId: Int, val apiHash: String, val dbKey: ByteArray, val selected: Set<Long> = emptySet()) {
    override fun toString() = "NativeTgCredentials(redacted)"
}

/** Credentials and TDLib database key are never included in preference sync or Android backup. */
private class NativeTgStore(context: Context) {
    private val file = File(context.noBackupFilesDir, "telegram-native-credentials.bin")
    private val alias = "booltvplus.telegram.native.aes.v1"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        }.generateKey()
    }
    fun load(): NativeTgCredentials? {
        if (!file.exists()) return null
        val raw = file.readBytes()
        require(raw.size > 28)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        val o = JSONObject(String(cipher.doFinal(raw.copyOfRange(12, raw.size)), Charsets.UTF_8))
        val a = o.getJSONArray("selected")
        return NativeTgCredentials(o.getInt("apiId"), o.getString("apiHash"), Base64.decode(o.getString("dbKey"), Base64.NO_WRAP),
            (0 until a.length()).map { a.getLong(it) }.toSet())
    }
    fun save(c: NativeTgCredentials) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val o = JSONObject().put("apiId", c.apiId).put("apiHash", c.apiHash)
            .put("dbKey", Base64.encodeToString(c.dbKey, Base64.NO_WRAP)).put("selected", JSONArray(c.selected.toList()))
        require(cipher.iv.size == 12)
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeBytes(cipher.iv + cipher.doFinal(o.toString().toByteArray(Charsets.UTF_8)))
        check(temp.renameTo(file)) { "Cannot save private Telegram session" }
    }
    fun clear() { file.delete(); File(file.parentFile, file.name + ".tmp").delete() }
}

internal enum class NativeTgPhase { OFF, STARTING, PHONE, QR, EMAIL, EMAIL_CODE, CODE, PASSWORD, READY, SIGNING_OUT, UNSUPPORTED, ERROR }
internal data class NativeTgChat(val id: Long, val title: String)
internal data class NativeTgState(
    val phase: NativeTgPhase = NativeTgPhase.OFF, val status: String = "", val qr: String = "",
    val chats: List<NativeTgChat> = emptyList(), val selected: Set<Long> = emptySet(),
    val busy: Boolean = false, val count: Int = 0, val configured: Boolean = false
)
internal data class NativeTgVideo(val chatId: Long, val messageId: Long, val fileId: Int, val unique: String,
    val title: String, val series: String, val season: Int, val episode: Int, val height: Int, val size: Long, val mime: String)

internal class TelegramNative(private val context: Context) {
    companion object {
        const val MOVIES = "telegram-local:movies"
        const val SERIES = "telegram-local:series"
        private const val MAX_CHATS = 20
        private const val MAX_PAGES = 3
        private const val MAX_SIZE = 4_500_000_000L
        fun category(id: String) = id == MOVIES || id == SERIES
        private fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(16).joinToString("") { "%02x".format(it.toInt() and 255) }
        private fun normalized(s: String) = s.lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").trim()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store = NativeTgStore(context)
    private val dir = File(context.noBackupFilesDir, "telegram-native")
    private val mediaDir = File(dir, "media")
    private var credentials: NativeTgCredentials? = null
    private var pendingPhone: String? = null
    fun connectPhone(value: String) {
        val cleaned = value.trim().replace(Regex("[ ()-]"), "")
        val number = if (cleaned.startsWith("00")) "+" + cleaned.drop(2) else cleaned
        if (!number.matches(Regex("\\+[1-9][0-9]{6,14}"))) {
            status(tr("הזן מספר טלפון עם קידומת מדינה, למשל +972", "Enter a phone number with country code, e.g. +972")); return
        }
        if (_state.value.phase == NativeTgPhase.PHONE) { phone(number); return }
        if (client != null) return
        if (BuildConfig.TELEGRAM_API_ID.toIntOrNull()?.let { it > 0 } != true ||
            !BuildConfig.TELEGRAM_API_HASH.matches(Regex("[0-9a-fA-F]{32}"))) {
            status(tr("חיבור Telegram טרם הוגדר על ידי מנהל האפליקציה.", "Telegram connection has not been configured by the app administrator.")); return
        }
        pendingPhone = number
        connect(BuildConfig.TELEGRAM_API_ID,BuildConfig.TELEGRAM_API_HASH)
    }
    @Volatile private var client: Client? = null
    private var generation = 0
    private var refreshJob: Job? = null
    private var chatJob: Job? = null
    @Volatile private var activeFile: Int? = null
    private var stream: TelegramStreamServer? = null
    private var cleanupJob: Job? = null
    private val downloadMutex = Mutex()
    private val readMutex = Mutex()
    private var rangeStart = -1L
    private var rangeEnd = -1L
    private var authorized = false
    private var disconnecting = false
    private var indexed = emptyMap<String, List<NativeTgVideo>>()
    private val _state = MutableStateFlow(NativeTgState())
    val state = _state.asStateFlow()
    private val _catalog = MutableStateFlow<M3u.Result?>(null)
    val catalog = _catalog.asStateFlow()
    private val _progress = MutableStateFlow<Int?>(null)
    val progress = _progress.asStateFlow()
    private fun update(f: (NativeTgState) -> NativeTgState) { _state.value = f(_state.value) }
    private fun status(s: String) = update { it.copy(status = s) }
    private fun phase(p: NativeTgPhase, msg: String = "", qr: String = "") = update { it.copy(phase = p, status = msg, qr = qr, busy = false) }
    private fun genericError(e: Throwable) = if (e is TdFailure) tr("Telegram החזיר שגיאה {0}. בדוק את הפרטים ונסה שוב.", "Telegram returned error {0}. Check the details and retry.", e.code) else tr("הפעולה ב־Telegram לא הצליחה. בדוק חיבור ונסה שוב.", "Telegram operation failed. Check connectivity and retry.")
    private class TdFailure(val code: Int) : IOException("TDLib error $code")
    private suspend fun request(function: TdApi.Function<*>): TdApi.Object = suspendCancellableCoroutine { cont ->
        val c = client ?: run { cont.resumeWithException(IOException("No Telegram client")); return@suspendCancellableCoroutine }
        try { c.send(function) { result ->
            if (cont.isActive) { if (result is TdApi.Error) cont.resumeWithException(TdFailure(result.code)) else cont.resume(result) }
        } } catch (e: Exception) { if (cont.isActive) cont.resumeWithException(e) }
    }
    fun restore() {
        if (client != null || credentials != null) return
        val c = try { store.load() } catch (_: Exception) { phase(NativeTgPhase.ERROR, tr("לא ניתן לקרוא את הסשן המוצפן. מחק את החיבור והגדר מחדש.", "Cannot read encrypted session. Reset the connection and set it up again.")); return }
        if (c != null) start(c)
    }
    fun connect(apiId: String, apiHash: String) {
        if (client != null) return
        val id = apiId.trim().toIntOrNull()
        val hash = apiHash.trim().lowercase(Locale.ROOT)
        if (id == null || id <= 0 || !hash.matches(Regex("[0-9a-f]{32}"))) {
            status(tr("יש להזין API ID ו־API Hash תקינים מ־my.telegram.org", "Enter a valid API ID and API Hash from my.telegram.org")); return
        }
        if (credentials != null) { start(credentials!!); return }
        val c = NativeTgCredentials(id, hash, ByteArray(32).also(SecureRandom()::nextBytes))
        try { store.save(c); start(c) } catch (_: Exception) { phase(NativeTgPhase.ERROR, tr("לא ניתן לשמור את פרטי החיבור במכשיר", "Unable to save connection details on this device")) }
    }
    private fun start(c: NativeTgCredentials) {
        credentials = c
        authorized = false
        _state.value = NativeTgState(NativeTgPhase.STARTING, configured = true, selected = c.selected)
        val g = ++generation
        try {
            dir.mkdirs()
            // TDLib is not open yet. Purge abandoned media after crashes/process kills; keep the encrypted session DB.
            mediaDir.deleteRecursively()
            mediaDir.mkdirs()
            Client.execute(TdApi.SetLogVerbosityLevel(0))
            client = Client.create({ update -> scope.launch { if (g == generation) handle(update) } }, null, null)
        } catch (_: LinkageError) { phase(NativeTgPhase.ERROR, tr("ספריית Telegram אינה זמינה במכשיר זה", "Telegram native library unavailable on this device")) }
        catch (_: Exception) { phase(NativeTgPhase.ERROR, tr("לא ניתן להפעיל את Telegram", "Unable to start Telegram")) }
    }
    private fun handle(obj: TdApi.Object) {
        when (obj) {
            is TdApi.UpdateAuthorizationState -> when (val a = obj.authorizationState) {
                is TdApi.AuthorizationStateWaitTdlibParameters -> {
                    val c = credentials ?: return
                    submit(TdApi.SetTdlibParameters().apply {
                        useTestDc = false; databaseDirectory = File(dir, "db").absolutePath; filesDirectory = mediaDir.absolutePath
                        databaseEncryptionKey = c.dbKey; useFileDatabase = true; useChatInfoDatabase = true; useMessageDatabase = true; useSecretChats = false
                        apiId = c.apiId; apiHash = c.apiHash; systemLanguageCode = Locale.getDefault().toLanguageTag().ifBlank { "en" }
                        deviceModel = Build.MODEL.ifBlank { "Android" }; systemVersion = Build.VERSION.RELEASE; applicationVersion = BuildConfig.VERSION_NAME
                    })
                }
                is TdApi.AuthorizationStateWaitPhoneNumber -> {
                    phase(NativeTgPhase.PHONE)
                    val number = pendingPhone; pendingPhone = null
                    number?.let(::phone)
                }
                is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> phase(NativeTgPhase.QR, qr = a.link)
                is TdApi.AuthorizationStateWaitEmailAddress -> phase(NativeTgPhase.EMAIL)
                is TdApi.AuthorizationStateWaitEmailCode -> phase(NativeTgPhase.EMAIL_CODE)
                is TdApi.AuthorizationStateWaitCode -> phase(NativeTgPhase.CODE)
                is TdApi.AuthorizationStateWaitPassword -> phase(NativeTgPhase.PASSWORD)
                is TdApi.AuthorizationStateReady -> { authorized = true; phase(NativeTgPhase.READY); loadChats(); refreshIfIdle() }
                is TdApi.AuthorizationStateLoggingOut, is TdApi.AuthorizationStateClosing -> phase(NativeTgPhase.SIGNING_OUT)
                is TdApi.AuthorizationStateClosed -> {
                    client = null; indexed = emptyMap(); _catalog.value = null
                    if (disconnecting) {
                        scope.launch {
                            withContext(Dispatchers.IO) { store.clear(); dir.deleteRecursively() }
                            credentials = null; authorized = false; disconnecting = false; _state.value = NativeTgState()
                        }
                    }
                    else phase(NativeTgPhase.ERROR, tr("החיבור נסגר. אפשר להתחבר מחדש.", "Connection closed. Reconnect."))
                }
                else -> phase(NativeTgPhase.UNSUPPORTED, tr("Telegram דורש אימות נוסף שאינו נתמך כאן. אפשר לבטל ולהשתמש בחשבון קיים.", "Telegram requires an additional verification not supported here. Cancel and use an existing account."))
            }
            is TdApi.UpdateFile -> if (activeFile == obj.file.id) {
                val size = obj.file.size.coerceAtLeast(obj.file.expectedSize)
                _progress.value = if (size > 0) ((obj.file.local.downloadedSize * 100L / size).coerceIn(0, 100)).toInt() else 0
            }
        }
    }
    private fun submit(f: TdApi.Function<*>) {
        if (_state.value.busy) return
        update { it.copy(busy = true, status = "") }
        scope.launch {
            try { withTimeout(60_000) { request(f) } }
            catch (e: TimeoutCancellationException) { status(tr("תם הזמן להמתנה ל־Telegram", "Telegram request timed out")) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (f is TdApi.SetTdlibParameters) phase(NativeTgPhase.ERROR, genericError(e)) else status(genericError(e)) }
            finally { update { it.copy(busy = false) } }
        }
    }
    fun phone(value: String) {
        if (_state.value.phase != NativeTgPhase.PHONE) return
        if (!value.trim().matches(Regex("\\+[1-9][0-9]{6,14}"))) { status(tr("הזן מספר טלפון עם קידומת מדינה, למשל +972", "Enter a phone number with country code, e.g. +972")); return }
        submit(TdApi.SetAuthenticationPhoneNumber(value.trim(), null))
    }
    fun qr() { if (_state.value.phase == NativeTgPhase.PHONE) submit(TdApi.RequestQrCodeAuthentication(longArrayOf())) }
    fun code(value: String) { if (_state.value.phase == NativeTgPhase.CODE && value.isNotBlank()) submit(TdApi.CheckAuthenticationCode(value.trim())) }
    fun password(value: String) { if (_state.value.phase == NativeTgPhase.PASSWORD && value.isNotBlank()) submit(TdApi.CheckAuthenticationPassword(value)) }
    fun email(value: String) { if (_state.value.phase == NativeTgPhase.EMAIL && value.contains('@')) submit(TdApi.SetAuthenticationEmailAddress(value.trim())) }
    fun emailCode(value: String) { if (_state.value.phase == NativeTgPhase.EMAIL_CODE && value.isNotBlank()) submit(TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(value.trim()))) }
    fun retry() { if (client == null) { credentials?.let(::start) ?: restore() } }
    fun disconnect() {
        pendingPhone = null
        refreshJob?.cancel(); chatJob?.cancel(); cancelDownload(); indexed = emptyMap(); _catalog.value = null
        val c = client
        if (c == null) {
            phase(NativeTgPhase.SIGNING_OUT)
            scope.launch { withContext(Dispatchers.IO) { store.clear(); dir.deleteRecursively() }; credentials = null; authorized = false; _state.value = NativeTgState() }
            return
        }
        disconnecting = true
        phase(NativeTgPhase.SIGNING_OUT)
        scope.launch {
            try { cleanupJob?.join(); withTimeout(60_000) { if (authorized) request(TdApi.LogOut()) else request(TdApi.Close()) } }
            catch (_: TimeoutCancellationException) { disconnecting = false; phase(NativeTgPhase.ERROR, tr("ניתוק החשבון לא אושר. נסה שוב.", "Logout was not confirmed. Retry.")) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { disconnecting = false; phase(NativeTgPhase.ERROR, genericError(e)) }
        }
    }
    fun loadChats() {
        if (_state.value.phase != NativeTgPhase.READY || chatJob?.isActive == true) return
        chatJob = scope.launch {
            try {
                val ids = linkedSetOf<Long>()
                for (list in listOf(TdApi.ChatListMain(), TdApi.ChatListArchive())) {
                    repeat(3) { try { withTimeout(20_000) { request(TdApi.LoadChats(list, 100)) } } catch (e: TdFailure) { if (e.code != 404) throw e } }
                    val result = withTimeout(30_000) { request(TdApi.GetChats(list, 300)) } as TdApi.Chats
                    ids.addAll(result.chatIds.toList())
                }
                ids.addAll(credentials?.selected.orEmpty())
                val chats = mutableListOf<NativeTgChat>()
                for (id in ids.take(620)) {
                    val chat = try { withTimeout(15_000) { request(TdApi.GetChat(id)) } as TdApi.Chat } catch (_: TdFailure) { continue }
                    if (!chat.hasProtectedContent && chat.type !is TdApi.ChatTypeSecret) chats.add(NativeTgChat(id, chat.title))
                }
                update { it.copy(chats = chats, status = tr("בחר שיחות וערוצים שברשותך לצפות בתוכן שלהם", "Select chats and channels whose content you are allowed to watch")) }
            } catch (e: TimeoutCancellationException) { status(tr("טעינת רשימת השיחות ארכה זמן רב מדי", "Chat list loading timed out")) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status(genericError(e)) }
        }
    }
    fun select(id: Long, checked: Boolean) {
        val c = credentials ?: return
        if (_state.value.phase != NativeTgPhase.READY || _state.value.chats.none { it.id == id }) return
        val next = if (checked) c.selected + id else c.selected - id
        if (next.size > MAX_CHATS) { status(tr("ניתן לבחור עד {0} שיחות", "Select up to {0} chats", MAX_CHATS)); return }
        try {
            val copy = c.copy(selected = next); store.save(copy); credentials = copy
            refreshJob?.cancel(); indexed = emptyMap(); _catalog.value = null
            update { it.copy(selected = next, count = 0, status = tr("הבחירה נשמרה. לחץ על רענון הספרייה.", "Selection saved. Refresh the library.")) }
        } catch (_: Exception) { status(tr("לא ניתן לשמור את הבחירה", "Could not save selection")) }
    }
    private fun readVideo(m: TdApi.Message): NativeTgVideo? {
        if (!m.canBeSaved || m.selfDestructType != null || m.autoDeleteIn > 0) return null
        val (f, name, height, mime) = when (val c = m.content) {
            is TdApi.MessageVideo -> { if (c.isSecret) return null; Quad(c.video.video, c.video.fileName.ifBlank { c.caption.text.lineSequence().firstOrNull().orEmpty() }, c.video.height, c.video.mimeType) }
            is TdApi.MessageDocument -> Quad(c.document.document, c.document.fileName.ifBlank { c.caption.text.lineSequence().firstOrNull().orEmpty() }, 0, c.document.mimeType)
            else -> return null
        }
        if (!mime.startsWith("video/", true) && !name.matches(Regex("(?i).+\\.(mp4|mkv|avi|mov|webm|m4v|ts)$"))) return null
        val size = f.size.coerceAtLeast(f.expectedSize)
        if (size <= 0 || size > MAX_SIZE || name.isBlank() || f.remote.uniqueId.isBlank()) return null
        val title = name.replace(Regex("(?i)\\.(mp4|mkv|avi|mov|webm|m4v|ts)$"), "").replace('_', ' ').trim().take(240)
        val (series, s, e) = NativeTelegramNames.classify(title)
        return NativeTgVideo(m.chatId, m.id, f.id, f.remote.uniqueId, title, series, s, e, height, size, mime)
    }
    private data class Quad(val file: TdApi.File, val name: String, val height: Int, val mime: String)
    fun refreshIfIdle() { if (refreshJob?.isActive != true) refresh() }
    fun refresh() {
        if (_state.value.phase != NativeTgPhase.READY) return
        val selected = credentials?.selected.orEmpty()
        refreshJob?.cancel()
        if (selected.isEmpty()) { indexed = emptyMap(); _catalog.value = null; update { it.copy(count = 0, busy = false) }; return }
        refreshJob = scope.launch {
            update { it.copy(busy = true, status = tr("מייבא סרטונים מהשיחות שבחרת…", "Importing videos from selected chats…")) }
            try {
                val videos = mutableListOf<NativeTgVideo>()
                var failures = 0
                for (id in selected) {
                    try {
                        val chat = withTimeout(30_000) { request(TdApi.GetChat(id)) } as TdApi.Chat
                        if (chat.hasProtectedContent || chat.type is TdApi.ChatTypeSecret) continue
                        for (filter in listOf(TdApi.SearchMessagesFilterVideo(), TdApi.SearchMessagesFilterDocument())) {
                            var next = 0L
                            for (page in 0 until MAX_PAGES) {
                                val r = withTimeout(35_000) { request(TdApi.SearchChatMessages().apply { chatId = id; query = ""; fromMessageId = next; offset = 0; limit = 100; this.filter = filter }) } as TdApi.FoundChatMessages
                                r.messages.mapNotNullTo(videos, ::readVideo)
                                if (r.nextFromMessageId == 0L || next == r.nextFromMessageId) break
                                next = r.nextFromMessageId
                            }
                        }
                    } catch (_: TimeoutCancellationException) { failures++ }
                    catch (_: TdFailure) { failures++ }
                }
                if (credentials?.selected != selected || _state.value.phase != NativeTgPhase.READY) return@launch
                val rows = videos.distinctBy { it.chatId to it.messageId }
                if (rows.isEmpty() && failures > 0) { status(tr("לא ניתן לרענן את ספריית Telegram. נסה שוב.", "Unable to refresh Telegram library. Retry.")); return@launch }
                indexed = rows.groupBy { if (it.series.isBlank()) "m:${it.unique}" else "s:${normalized(it.series)}" }.mapKeys { "plusvod:tg-local:${hash(it.key)}" }
                val all = indexed.map { (id, list) -> val x = list.first(); VodItem(id, x.series.ifBlank { x.title }, "", "", "", "", x.series.isNotBlank(), src = TG_NATIVE) }
                _catalog.value = M3u.Result(emptyList(), emptyMap(), listOf(Category(MOVIES, tr("סרטים · Telegram מקומי", "Movies · Telegram local")), Category(SERIES, tr("סדרות · Telegram מקומי", "Series · Telegram local"))), mapOf(MOVIES to all.filterNot { it.series }.toMutableList(), SERIES to all.filter { it.series }.toMutableList()), null)
                update { it.copy(count = all.size, status = if (failures == 0) tr("נמצאו {0} כותרים", "Found {0} titles", all.size) else tr("נמצאו {0} כותרים; חלק מהשיחות לא נטענו", "Found {0} titles; some chats could not be loaded", all.size)) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { status(genericError(e)) }
            finally { update { it.copy(busy = false) } }
        }
    }
    fun detail(item: VodItem): DetailState {
        val rows = indexed[item.id].orEmpty()
        if (rows.isEmpty()) return DetailState(item, false, error = tr("רענן את ספריית Telegram", "Refresh Telegram library"))
        val seasons = if (!item.series) emptyMap() else rows.groupBy { it.season }.toSortedMap().mapKeys { it.key.toString() }.mapValues { (_, list) ->
            list.groupBy { it.episode }.toSortedMap().map { (number, entries) -> val first = entries.first(); Episode("${item.id}:${first.season}:$number", number.toString(), first.title, "", "", "") }
        }
        return DetailState(item, false, title = item.name, movie = if (!item.series) meta(item) else null, seasons = seasons)
    }
    fun meta(item: VodItem, season: String = "", episode: String = ""): VodMeta = VodMeta(if (item.series) "series" else "direct", item.id, "", item.name, "", "", season, episode, query = item.name, src = TG_NATIVE)
    /** Start a private loopback endpoint immediately. The player pulls only requested byte ranges. */
    suspend fun prepare(meta: VodMeta): VodMeta {
        cleanupJob?.join()
        return downloadMutex.withLock {
            check(_state.value.phase == NativeTgPhase.READY && activeFile == null)
            val rows = indexed[meta.id].orEmpty().filter { meta.kind != "series" || (it.season.toString() == meta.season && it.episode.toString() == meta.episode) }.sortedByDescending { it.height }
            val best = rows.firstOrNull() ?: throw IOException("Not available")
            for (row in rows.filter { it.unique == best.unique }) {
                if (row.chatId !in credentials?.selected.orEmpty()) continue
                try {
                    val chat = withTimeout(20_000) { request(TdApi.GetChat(row.chatId)) } as TdApi.Chat
                    if (chat.hasProtectedContent || chat.type is TdApi.ChatTypeSecret) continue
                    val msg = withTimeout(20_000) { request(TdApi.GetMessage(row.chatId, row.messageId)) } as TdApi.Message
                    val fresh = readVideo(msg)?.takeIf { it.unique == row.unique } ?: continue
                    val local = withTimeout(20_000) { request(TdApi.GetFile(fresh.fileId)) } as TdApi.File
                    val size = local.size.takeIf { it > 0 } ?: fresh.size
                    if (mediaDir.usableSpace < 128_000_000L && !local.local.isDownloadingCompleted) throw IOException("Insufficient storage")
                    activeFile = fresh.fileId; rangeStart = -1; rangeEnd = -1
                    val endpoint = TelegramStreamServer(size, fresh.mime) { offset, maximum, alive ->
                        runBlocking(Dispatchers.IO) { readAvailable(fresh.fileId, size, offset, maximum, alive) }
                    }
                    stream = endpoint
                    return@withLock meta.copy(url = endpoint.url, alts = emptyList())
                } catch (_: TimeoutCancellationException) { cancelDownload() }
                catch (e: CancellationException) { cancelDownload(); throw e }
                catch (_: Exception) { cancelDownload(); if (cleanupJob?.isActive == true) break }
            }
            throw IOException("Telegram video unavailable or insufficient storage")
        }
    }
    private suspend fun readAvailable(id: Int, size: Long, offset: Long, maximum: Int, alive: () -> Boolean): ByteArray = readMutex.withLock {
        if (offset >= size) return@withLock ByteArray(0)
        fun checkOpen() { if (activeFile != id || !alive()) throw IOException("Playback closed") }
        val data = withTimeout(28_000) {
            while (true) {
                checkOpen()
                val prefix = (withTimeout(8_000) { request(TdApi.GetFileDownloadedPrefixSize(id, offset)) } as TdApi.FileDownloadedPrefixSize).size
                if (prefix > 0) {
                    val count = minOf(prefix, maximum.toLong(), size - offset)
                    try {
                        val part = withTimeout(8_000) { request(TdApi.ReadFilePart(id, offset, count)) } as TdApi.Data
                        if (part.data.isNotEmpty()) return@withTimeout part.data
                    } catch (_: TdFailure) { /* TDLib may move a completed partial file; recheck. */ }
                }
                checkOpen()
                if (offset < rangeStart || offset >= rangeEnd) {
                    if (mediaDir.usableSpace < 64_000_000L) throw IOException("Insufficient storage")
                    val window = minOf(16L * 1024 * 1024, size - offset)
                    withTimeout(8_000) { request(TdApi.DownloadFile(id, 32, offset, window, false)) }
                    rangeStart = offset; rangeEnd = offset + window
                } else {
                    val state = withTimeout(8_000) { request(TdApi.GetFile(id)) } as TdApi.File
                    if (!state.local.isDownloadingActive && !state.local.isDownloadingCompleted) {
                        val window = minOf(16L * 1024 * 1024, size - offset)
                        withTimeout(8_000) { request(TdApi.DownloadFile(id, 32, offset, window, false)) }
                        rangeStart = offset; rangeEnd = offset + window
                    }
                }
                delay(100)
            }
            @Suppress("UNREACHABLE_CODE")
            ByteArray(0)
        }
        checkOpen(); data
    }
    /** Close the endpoint first, then cancel the request and delete only the played media. */
    fun cancelDownload() {
        stream?.close(); stream = null
        val id = activeFile; activeFile = null; _progress.value = null
        if (id == null) return
        cleanupJob = scope.launch {
            downloadMutex.withLock {
                readMutex.withLock {
                    try {
                        withTimeout(10_000) { request(TdApi.CancelDownloadFile(id, false)) }
                    } catch (e: CancellationException) { if (e !is TimeoutCancellationException) throw e }
                    catch (_: Exception) { }
                    try { withTimeout(20_000) { request(TdApi.DeleteFile(id)) } }
                    catch (e: CancellationException) { if (e !is TimeoutCancellationException) throw e }
                    catch (_: Exception) { }
                    // If TDLib cannot delete now, the startup purge removes leftover media.
                }
            }
        }
    }
    fun clearDownloaded() {
        if (_state.value.phase != NativeTgPhase.READY || activeFile != null || cleanupJob?.isActive == true) return
        scope.launch {
            try { withTimeout(60_000) { request(TdApi.OptimizeStorage().apply { size = 0; ttl = 0; count = 0; immunityDelay = 0; fileTypes = emptyArray(); chatIds = longArrayOf(); excludeChatIds = longArrayOf(); returnDeletedFileStatistics = false; chatLimit = 0 }) }; status(tr("מטמון המדיה נוקה", "Media cache cleared")) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { status(genericError(e)) }
        }
    }
    fun close() {
        refreshJob?.cancel(); chatJob?.cancel(); cancelDownload()
        // A final close must not cancel the queued DeleteFile operation before it runs.
        val pending = cleanupJob
        scope.launch {
            pending?.join()
            runCatching { client?.send(TdApi.Close()) {} }
            generation++; scope.cancel()
        }
    }
}
