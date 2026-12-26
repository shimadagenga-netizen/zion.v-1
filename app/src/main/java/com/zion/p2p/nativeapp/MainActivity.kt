package com.zion.p2p.nativeapp

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val uiScope = CoroutineScope(Dispatchers.Main + Job())
    private lateinit var db: ZionDbHelper
    private lateinit var glView: LiquidGlassSurfaceView
    private lateinit var mesh: ZionMeshClient

    private var identity: ZionIdentity? = null
    private var myNick: String = "@zion"
    private var activePeerPubkey: String? = null

    // Root screens
    private lateinit var rootFrame: FrameLayout
    private lateinit var screenLogin: ScrollView
    private lateinit var screenChats: LinearLayout
    private lateinit var screenChat: LinearLayout
    private lateinit var settingsOverlay: FrameLayout

    // Key views tracked for OpenGL Liquid Glass quads
    private val trackedStaticGlass = mutableListOf<Pair<View, Float>>() // view -> radiusDp
    private lateinit var chatsRecycler: RecyclerView
    private lateinit var msgsRecycler: RecyclerView
    private lateinit var chatsAdapter: ChatsAdapter
    private lateinit var msgsAdapter: MsgsAdapter

    private lateinit var meshBadgeChats: TextView
    private lateinit var fpsBadgeChats: TextView
    private lateinit var nickHeaderText: TextView
    private lateinit var searchInput: EditText
    private lateinit var chatPeerTitle: TextView
    private lateinit var chatPeerSub: TextView
    private lateinit var msgInput: EditText
    private lateinit var composerDock: LinearLayout

    private var allChats: List<ChatItem> = emptyList()
    private var currentMsgs: List<MsgItem> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        db = ZionDbHelper(this)
        mesh = ZionMeshClient(
            onStatusChanged = { conn, total ->
                runOnUiThread {
                    if (::meshBadgeChats.isInitialized) {
                        meshBadgeChats.text = "MESH:$conn/$total"
                    }
                }
            },
            onDirectoryUpdated = {
                runOnUiThread { filterAndRenderChats() }
            },
            onMessageReceived = { peerPub, peerNick, msg ->
                db.upsertChat(peerPub, peerNick.removePrefix("@"), "$peerNick#${peerPub.take(4).uppercase()}")
                val isOpen = (activePeerPubkey == peerPub)
                val inserted = db.insertMessage(msg, incrementUnread = !isOpen && !msg.isMe)
                if (inserted) {
                    runOnUiThread {
                        refreshChatsFromDb()
                        if (isOpen) refreshMessagesFromDb(scrollBottom = true)
                    }
                }
            }
        )

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        glView = LiquidGlassSurfaceView(this).apply {
            setFpsListener { fps ->
                runOnUiThread {
                    if (::fpsBadgeChats.isInitialized) {
                        fpsBadgeChats.text = "${fps} FPS"
                    }
                }
            }
        }
        rootFrame.addView(glView, FrameLayout.LayoutParams(MATCH, MATCH))

        buildLoginScreen()
        buildChatsScreen()
        buildChatScreen()
        buildSettingsOverlay()

        setContentView(rootFrame)
        applyCurrentThemeToGlAndViews()

        // Sync glass quads on any layout/scroll
        rootFrame.viewTreeObserver.addOnGlobalLayoutListener { syncLiquidGlassQuads() }

        // Auto-restore saved identity
        val prefs = getSharedPreferences("zion_native_auth", Context.MODE_PRIVATE)
        val savedSeed = prefs.getString("seed", null)
        val savedNick = prefs.getString("nick", null)
        if (!savedSeed.isNullOrBlank() && !savedNick.isNullOrBlank()) {
            loginWithSeed(savedSeed, savedNick, save = false)
        } else {
            showScreen("login")
        }
    }

    override fun onResume() {
        super.onResume()
        glView.onResume()
        syncLiquidGlassQuads()
    }

    override fun onPause() {
        super.onPause()
        glView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        mesh.stop()
    }

    // =========================================================
    // SCREEN 1: LOGIN / 12-WORD RECOVERY
    // =========================================================
    private fun buildLoginScreen() {
        screenLogin = ScrollView(this).apply {
            visibility = View.GONE
            isFillViewport = true
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(44), dp(22), dp(36))
        }

        val title = TextView(this).apply {
            text = "ZION // P2P NATIVE"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ThemeManager.accentColor(this@MainActivity))
            gravity = Gravity.CENTER
        }
        val sub = TextView(this).apply {
            text = "OpenGL ES 60 FPS · SQLite · Совместимо с @neo#63DC"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(ThemeManager.accentSoft(this@MainActivity))
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(24))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(18))
            background = makeBorderDrawable(Color.TRANSPARENT, ThemeManager.borderColor(this@MainActivity), dp(22).toFloat())
        }
        trackedStaticGlass.add(card to 22f)

        val nickInput = EditText(this).apply {
            hint = "Твой ник (например @neo)"
            setText("@neo")
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(ThemeManager.textPrimary(this@MainActivity))
            setHintTextColor(ThemeManager.textHint(this@MainActivity))
            background = makeBorderDrawable(Color.parseColor("#33000000"), ThemeManager.borderColor(this@MainActivity), dp(14).toFloat())
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val seedInput = EditText(this).apply {
            hint = "Вставь 12 слов для входа (или оставь пустым для нового ключа)"
            minLines = 3
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ThemeManager.textPrimary(this@MainActivity))
            setHintTextColor(ThemeManager.textHint(this@MainActivity))
            background = makeBorderDrawable(Color.parseColor("#33000000"), ThemeManager.borderColor(this@MainActivity), dp(14).toFloat())
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val enterBtn = makePillButton("ВОЙТИ / СОЗДАТЬ КЛЮЧ", true) {
            val rawNick = nickInput.text.toString().trim().ifEmpty { "@zion" }
            val formattedNick = if (rawNick.startsWith("@")) rawNick else "@$rawNick"
            val rawSeed = seedInput.text.toString().trim()
            val seedToUse = if (rawSeed.split(Regex("\\s+")).size >= 6) rawSeed else ZionCrypto.generateSeed12()
            loginWithSeed(seedToUse, formattedNick, save = true)
        }

        card.addView(nickInput, lp(MATCH, WRAP, bottom = dp(12)))
        card.addView(seedInput, lp(MATCH, WRAP, bottom = dp(16)))
        card.addView(enterBtn, lp(MATCH, dp(48)))

        box.addView(title)
        box.addView(sub)
        box.addView(card, lp(MATCH, WRAP))
        screenLogin.addView(box, FrameLayout.LayoutParams(MATCH, WRAP))
        rootFrame.addView(screenLogin, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun loginWithSeed(seed: String, nick: String, save: Boolean) {
        uiScope.launch {
            val id = withContext(Dispatchers.Default) { ZionCrypto.deriveIdentityFromSeed(seed) }
            identity = id
            myNick = if (id.isFounderNeo) "@neo" else nick
            if (save) {
                getSharedPreferences("zion_native_auth", Context.MODE_PRIVATE).edit()
                    .putString("seed", id.seed)
                    .putString("nick", myNick)
                    .apply()
            }
            nickHeaderText.text = "$myNick#${id.tag}"
            refreshChatsFromDb()
            showScreen("chats")
            mesh.start(id, myNick)
        }
    }

    // =========================================================
    // SCREEN 2: CHATS LIST
    // =========================================================
    private fun buildChatsScreen() {
        screenChats = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        // Edge-to-edge Liquid Glass Top Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        trackedStaticGlass.add(topBar to 0f)

        val titleCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        nickHeaderText = TextView(this).apply {
            text = "@neo#63DC"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ThemeManager.accentColor(this@MainActivity))
        }
        val badgesRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        meshBadgeChats = TextView(this).apply {
            text = "MESH:0/4"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(ThemeManager.accentSoft(this@MainActivity))
            setPadding(0, dp(2), dp(10), 0)
        }
        fpsBadgeChats = TextView(this).apply {
            text = "60 FPS"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(ThemeManager.accentColor(this@MainActivity))
            setPadding(0, dp(2), 0, 0)
        }
        badgesRow.addView(meshBadgeChats)
        badgesRow.addView(fpsBadgeChats)
        titleCol.addView(nickHeaderText)
        titleCol.addView(badgesRow)

        val settingsBtn = makePillButton("⚙ Темы", false) { openSettingsOverlay() }
        topBar.addView(titleCol, LinearLayout.LayoutParams(0, WRAP, 1f))
        topBar.addView(settingsBtn, lp(WRAP, dp(36)))
        screenChats.addView(topBar, lp(MATCH, WRAP))

        // Search / Add by Nick or zion://add/...
        val searchWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(6))
        }
        searchInput = EditText(this).apply {
            hint = "Ник, Nick#TAG или zion://add/..."
            setSingleLine(true)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(ThemeManager.textPrimary(this@MainActivity))
            setHintTextColor(ThemeManager.textHint(this@MainActivity))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = Color.TRANSPARENT.let { makeBorderDrawable(it, ThemeManager.borderColor(this@MainActivity), dp(22).toFloat()) }
        }
        trackedStaticGlass.add(searchInput to 22f)
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim() ?: ""
                if (q.startsWith("zion://add/")) {
                    val parsed = ZionCrypto.parseInviteCode(q)
                    if (parsed != null) {
                        val (n, pub) = parsed
                        db.upsertChat(pub, n.removePrefix("@"), "$n#${pub.take(4).uppercase()}")
                        searchInput.setText("")
                        refreshChatsFromDb()
                        openChat(pub)
                        return
                    }
                }
                filterAndRenderChats()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        searchWrap.addView(searchInput, LinearLayout.LayoutParams(MATCH, dp(44)))
        screenChats.addView(searchWrap, lp(MATCH, WRAP))

        chatsRecycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            setPadding(dp(12), dp(6), dp(12), dp(16))
            clipToPadding = false
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) { syncLiquidGlassQuads() }
            })
        }
        chatsAdapter = ChatsAdapter { chat -> openChat(chat.pubkey) }
        chatsRecycler.adapter = chatsAdapter
        screenChats.addView(chatsRecycler, LinearLayout.LayoutParams(MATCH, 0, 1f))

        rootFrame.addView(screenChats, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    // =========================================================
    // SCREEN 3: ACTIVE CHAT
    // =========================================================
    private fun buildChatScreen() {
        screenChat = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        // Edge-to-edge Chat Header
        val chatTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(12), dp(10))
        }
        trackedStaticGlass.add(chatTop to 0f)

        val backBtn = makePillButton("←", false) {
            activePeerPubkey = null
            showScreen("chats")
        }
        val peerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
        }
        chatPeerTitle = TextView(this).apply {
            text = "Peer"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(ThemeManager.accentColor(this@MainActivity))
        }
        chatPeerSub = TextView(this).apply {
            text = "E2EE · AES-256-GCM · P2P"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            setTextColor(ThemeManager.accentSoft(this@MainActivity))
        }
        peerCol.addView(chatPeerTitle)
        peerCol.addView(chatPeerSub)

        chatTop.addView(backBtn, lp(dp(42), dp(38)))
        chatTop.addView(peerCol, LinearLayout.LayoutParams(0, WRAP, 1f))
        screenChat.addView(chatTop, lp(MATCH, WRAP))

        // Messages RecyclerView (strictly above composer — ZERO overlap!)
        msgsRecycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity).apply { stackFromEnd = true }
            setPadding(dp(12), dp(10), dp(12), dp(14))
            clipToPadding = false
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) { syncLiquidGlassQuads() }
            })
        }
        msgsAdapter = MsgsAdapter()
        msgsRecycler.adapter = msgsAdapter
        screenChat.addView(msgsRecycler, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // Bottom Liquid Glass Composer Bar
        composerDock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(10))
        }
        msgInput = EditText(this).apply {
            hint = "Сообщение (E2EE)..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(ThemeManager.textPrimary(this@MainActivity))
            setHintTextColor(ThemeManager.textHint(this@MainActivity))
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = makeBorderDrawable(Color.TRANSPARENT, ThemeManager.borderColor(this@MainActivity), dp(22).toFloat())
        }
        trackedStaticGlass.add(msgInput to 22f)

        val sendBtn = makePillButton("➤", true) {
            val txt = msgInput.text.toString().trim()
            val peer = activePeerPubkey ?: return@makePillButton
            if (txt.isEmpty()) return@makePillButton
            msgInput.setText("")
            uiScope.launch {
                val sent = withContext(Dispatchers.Default) { mesh.sendTextMessage(peer, txt) }
                if (sent != null) {
                    db.insertMessage(sent, incrementUnread = false)
                    refreshMessagesFromDb(scrollBottom = true)
                    refreshChatsFromDb()
                }
            }
        }
        trackedStaticGlass.add(sendBtn to 22f)

        composerDock.addView(msgInput, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(8) })
        composerDock.addView(sendBtn, lp(dp(48), dp(44)))
        screenChat.addView(composerDock, lp(MATCH, WRAP))

        rootFrame.addView(screenChat, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    // =========================================================
    // SETTINGS OVERLAY (Themes, Glass Mode, 10 HD Wallpapers, Invite & 12 Words)
    // =========================================================
    private fun buildSettingsOverlay() {
        settingsOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#B0000000"))
            visibility = View.GONE
            setOnClickListener { settingsOverlay.visibility = View.GONE }
        }
        rootFrame.addView(settingsOverlay, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun openSettingsOverlay() {
        settingsOverlay.removeAllViews()
        val scroll = ScrollView(this).apply {
            setBackgroundColor(ThemeManager.drawerBg(this@MainActivity))
            setPadding(dp(18), dp(24), dp(18), dp(28))
            setOnClickListener {} // block backdrop tap
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val head = TextView(this).apply {
            text = "НАСТРОЙКИ ZION NATIVE"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ThemeManager.accentColor(this@MainActivity))
            setPadding(0, 0, 0, dp(14))
        }
        col.addView(head)

        // Theme switcher
        col.addView(makeSectionLabel("Тема интерфейса"))
        val themeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnMatrix = makePillButton("🟢 Матрица 1", !ThemeManager.isFelix(this)) {
            ThemeManager.setTheme(this, ThemeManager.THEME_MATRIX)
            applyCurrentThemeToGlAndViews()
            openSettingsOverlay()
        }
        val btnFelix = makePillButton("🌸 Феликс Kawaii", ThemeManager.isFelix(this)) {
            ThemeManager.setTheme(this, ThemeManager.THEME_FELIX)
            if (ThemeManager.WALLPAPERS.firstOrNull { it.id == ThemeManager.getWallpaper(this) }?.isFelix != true) {
                ThemeManager.setWallpaper(this, "sakura")
            }
            applyCurrentThemeToGlAndViews()
            openSettingsOverlay()
        }
        themeRow.addView(btnMatrix, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(8) })
        themeRow.addView(btnFelix, LinearLayout.LayoutParams(0, dp(40), 1f))
        col.addView(themeRow, lp(MATCH, WRAP, bottom = dp(16)))

        // Glass quality
        col.addView(makeSectionLabel("OpenGL Жидкое стекло"))
        val glassRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val curG = ThemeManager.getGlassMode(this)
        listOf(
            ThemeManager.GLASS_ULTRA to "Ультра GL",
            ThemeManager.GLASS_ECO to "Эко",
            ThemeManager.GLASS_OFF to "Выкл"
        ).forEachIndexed { idx, (mode, lbl) ->
            val b = makePillButton(lbl, curG == mode) {
                ThemeManager.setGlassMode(this, mode)
                applyCurrentThemeToGlAndViews()
                openSettingsOverlay()
            }
            glassRow.addView(b, LinearLayout.LayoutParams(0, dp(38), 1f).apply { if (idx < 2) rightMargin = dp(6) })
        }
        col.addView(glassRow, lp(MATCH, WRAP, bottom = dp(16)))

        // Wallpapers horizontal strip (Matrix first, Felix after)
        col.addView(makeSectionLabel("Обои чата (10 HD + Дождь)"))
        val wpScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val wpRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val curWp = ThemeManager.getWallpaper(this)
        ThemeManager.WALLPAPERS.forEach { wp ->
            val b = makePillButton(wp.label, curWp == wp.id) {
                ThemeManager.setWallpaper(this, wp.id)
                applyCurrentThemeToGlAndViews()
                openSettingsOverlay()
            }
            wpRow.addView(b, lp(WRAP, dp(38), right = dp(8)))
        }
        wpScroll.addView(wpRow)
        col.addView(wpScroll, lp(MATCH, WRAP, bottom = dp(18)))

        // Account actions
        col.addView(makeSectionLabel("Аккаунт и P2P"))
        col.addView(makePillButton("Скопировать мой zion://add/...", false) {
            val id = identity ?: return@makePillButton
            copyToClipboard("zion_invite", ZionCrypto.buildInviteCode(myNick, id.pubHex))
            Toast.makeText(this, "Ссылка zion://add/... скопирована", Toast.LENGTH_SHORT).show()
        }, lp(MATCH, dp(42), bottom = dp(8)))

        col.addView(makePillButton("Скопировать 12 слов восстановления", false) {
            val id = identity ?: return@makePillButton
            copyToClipboard("zion_seed", id.seed)
            Toast.makeText(this, "12 слов скопированы", Toast.LENGTH_SHORT).show()
        }, lp(MATCH, dp(42), bottom = dp(8)))

        col.addView(makePillButton("Закрыть настройки", true) {
            settingsOverlay.visibility = View.GONE
        }, lp(MATCH, dp(44), top = dp(10)))

        scroll.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        settingsOverlay.addView(scroll, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        settingsOverlay.visibility = View.VISIBLE
    }

    // =========================================================
    // NAVIGATION, THEME & OPENGL QUAD SYNC
    // =========================================================
    private fun showScreen(name: String) {
        screenLogin.visibility = if (name == "login") View.VISIBLE else View.GONE
        screenChats.visibility = if (name == "chats") View.VISIBLE else View.GONE
        screenChat.visibility = if (name == "chat") View.VISIBLE else View.GONE
        rootFrame.post { syncLiquidGlassQuads() }
    }

    private fun openChat(peerPubkey: String) {
        activePeerPubkey = peerPubkey
        db.clearUnread(peerPubkey)
        val chat = allChats.firstOrNull { it.pubkey == peerPubkey }
        chatPeerTitle.text = chat?.name ?: peerPubkey.take(8)
        chatPeerSub.text = "${chat?.nick ?: "@peer"} · E2EE P2P"
        refreshMessagesFromDb(scrollBottom = true)
        refreshChatsFromDb()
        showScreen("chat")
    }

    private fun refreshChatsFromDb() {
        allChats = db.getAllChats()
        filterAndRenderChats()
    }

    private fun filterAndRenderChats() {
        val q = if (::searchInput.isInitialized) searchInput.text.toString().trim().lowercase() else ""
        val base = allChats.toMutableList()
        if (q.isNotEmpty()) {
            // Also surface matching peers from live Nostr directory!
            val existing = base.map { it.pubkey }.toSet()
            mesh.directory.values.forEach { d ->
                if (d.pubkey !in existing && d.pubkey != identity?.pubHex) {
                    val full = "${d.nick}#${d.tag}".lowercase()
                    if (full.contains(q) || d.pubkey.startsWith(q)) {
                        base.add(ChatItem(d.pubkey, d.nick.removePrefix("@"), "${d.nick}#${d.tag}", "Нажми, чтобы написать", 0L, 0))
                    }
                }
            }
        }
        val filtered = if (q.isEmpty()) base else base.filter {
            it.name.lowercase().contains(q) || it.nick.lowercase().contains(q) || it.pubkey.startsWith(q)
        }
        chatsAdapter.submit(filtered)
        rootFrame.post { syncLiquidGlassQuads() }
    }

    private fun refreshMessagesFromDb(scrollBottom: Boolean) {
        val peer = activePeerPubkey ?: return
        currentMsgs = db.getMessages(peer)
        msgsAdapter.submit(currentMsgs)
        if (scrollBottom && currentMsgs.isNotEmpty()) {
            msgsRecycler.scrollToPosition(currentMsgs.size - 1)
        }
        rootFrame.post { syncLiquidGlassQuads() }
    }

    private fun applyCurrentThemeToGlAndViews() {
        val wpId = ThemeManager.getWallpaper(this)
        val wpItem = ThemeManager.WALLPAPERS.firstOrNull { it.id == wpId }
        glView.setThemeAndWallpaper(
            isFelix = ThemeManager.isFelix(this),
            wallpaperAsset = wpItem?.assetFile,
            isRain = (wpId == "rain"),
            glassMode = ThemeManager.getGlassMode(this)
        )
        if (::nickHeaderText.isInitialized) {
            nickHeaderText.setTextColor(ThemeManager.accentColor(this))
            meshBadgeChats.setTextColor(ThemeManager.accentSoft(this))
            fpsBadgeChats.setTextColor(ThemeManager.accentColor(this))
            searchInput.setTextColor(ThemeManager.textPrimary(this))
            searchInput.setHintTextColor(ThemeManager.textHint(this))
            searchInput.background = makeBorderDrawable(Color.TRANSPARENT, ThemeManager.borderColor(this), dp(22).toFloat())
            chatPeerTitle.setTextColor(ThemeManager.accentColor(this))
            chatPeerSub.setTextColor(ThemeManager.accentSoft(this))
            msgInput.setTextColor(ThemeManager.textPrimary(this))
            msgInput.setHintTextColor(ThemeManager.textHint(this))
            msgInput.background = makeBorderDrawable(Color.TRANSPARENT, ThemeManager.borderColor(this), dp(22).toFloat())
            chatsAdapter.notifyDataSetChanged()
            msgsAdapter.notifyDataSetChanged()
        }
        rootFrame.post { syncLiquidGlassQuads() }
    }

    private fun syncLiquidGlassQuads() {
        val out = mutableListOf<GlassQuad>()
        val rootLoc = IntArray(2)
        rootFrame.getLocationOnScreen(rootLoc)
        val loc = IntArray(2)

        fun addViewQuad(v: View, radiusPx: Float, clipTop: Float? = null, clipBottom: Float? = null) {
            if (!v.isShown || v.width < 12 || v.height < 12) return
            v.getLocationOnScreen(loc)
            val left = (loc[0] - rootLoc[0]).toFloat()
            var top = (loc[1] - rootLoc[1]).toFloat()
            var bottom = top + v.height
            if (clipTop != null) top = maxOf(top, clipTop)
            if (clipBottom != null) bottom = minOf(bottom, clipBottom)
            val h = bottom - top
            if (h >= 12f) {
                out.add(GlassQuad(left, top, v.width.toFloat(), h, radiusPx))
            }
        }

        // Static UI bars/inputs
        trackedStaticGlass.forEach { (v, radDp) -> addViewQuad(v, dp(radDp.toInt()).toFloat()) }

        // Visible chat cards (clipped strictly to chatsRecycler!)
        if (screenChats.visibility == View.VISIBLE) {
            chatsRecycler.getLocationOnScreen(loc)
            val cTop = (loc[1] - rootLoc[1]).toFloat()
            val cBot = cTop + chatsRecycler.height
            for (i in 0 until chatsRecycler.childCount) {
                addViewQuad(chatsRecycler.getChildAt(i), dp(18).toFloat(), cTop, cBot)
            }
        }

        // Visible message bubbles (clipped strictly to msgsRecycler — zero bleed over bottom bar!)
        if (screenChat.visibility == View.VISIBLE) {
            msgsRecycler.getLocationOnScreen(loc)
            val mTop = (loc[1] - rootLoc[1]).toFloat()
            val mBot = mTop + msgsRecycler.height
            for (i in 0 until msgsRecycler.childCount) {
                val row = msgsRecycler.getChildAt(i) as? ViewGroup ?: continue
                if (row.childCount > 0) {
                    addViewQuad(row.getChildAt(0), dp(18).toFloat(), mTop, mBot)
                }
            }
        }

        glView.updateGlassQuads(out)
    }

    // =========================================================
    // RECYCLERVIEW ADAPTERS
    // =========================================================
    private inner class ChatsAdapter(private val onClick: (ChatItem) -> Unit) :
        RecyclerView.Adapter<ChatsAdapter.VH>() {
        private var items: List<ChatItem> = emptyList()
        fun submit(newItems: List<ChatItem>) { items = newItems; notifyDataSetChanged() }

        inner class VH(val card: LinearLayout, val nameTv: TextView, val subTv: TextView, val badgeTv: TextView) :
            RecyclerView.ViewHolder(card)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val card = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) }
            }
            val col = LinearLayout(parent.context).apply { orientation = LinearLayout.VERTICAL }
            val nameTv = TextView(parent.context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setTypeface(null, Typeface.BOLD)
            }
            val subTv = TextView(parent.context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 1
            }
            col.addView(nameTv)
            col.addView(subTv)
            val badgeTv = TextView(parent.context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(2), dp(8), dp(2))
            }
            card.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
            card.addView(badgeTv)
            return VH(card, nameTv, subTv, badgeTv)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            val glassOff = ThemeManager.getGlassMode(this@MainActivity) == ThemeManager.GLASS_OFF
            holder.card.background = makeBorderDrawable(
                if (glassOff) ThemeManager.cardFallbackBg(this@MainActivity) else Color.TRANSPARENT,
                ThemeManager.borderColor(this@MainActivity),
                dp(18).toFloat()
            )
            holder.nameTv.text = "${item.name}  ${item.nick}"
            holder.nameTv.setTextColor(ThemeManager.textPrimary(this@MainActivity))
            holder.subTv.text = item.lastText.ifEmpty { "Нажми, чтобы открыть чат" }
            holder.subTv.setTextColor(ThemeManager.accentSoft(this@MainActivity))
            if (item.unread > 0) {
                holder.badgeTv.visibility = View.VISIBLE
                holder.badgeTv.text = item.unread.toString()
                holder.badgeTv.setTextColor(Color.BLACK)
                holder.badgeTv.background = makeBorderDrawable(ThemeManager.accentColor(this@MainActivity), Color.TRANSPARENT, dp(12).toFloat())
            } else {
                holder.badgeTv.visibility = View.GONE
            }
            holder.card.setOnClickListener {
                db.upsertChat(item.pubkey, item.name, item.nick)
                onClick(item)
            }
        }
    }

    private inner class MsgsAdapter : RecyclerView.Adapter<MsgsAdapter.VH>() {
        private var items: List<MsgItem> = emptyList()
        private val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        fun submit(newItems: List<MsgItem>) { items = newItems; notifyDataSetChanged() }

        inner class VH(val row: LinearLayout, val bubble: LinearLayout, val bodyTv: TextView, val metaTv: TextView) :
            RecyclerView.ViewHolder(row)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = RecyclerView.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) }
            }
            val bubble = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(9), dp(14), dp(8))
            }
            val bodyTv = TextView(parent.context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            }
            val metaTv = TextView(parent.context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                gravity = Gravity.END
                setPadding(0, dp(3), 0, 0)
            }
            bubble.addView(bodyTv)
            bubble.addView(metaTv)
            row.addView(bubble, LinearLayout.LayoutParams(WRAP, WRAP))
            return VH(row, bubble, bodyTv, metaTv)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            val m = items[position]
            val glassOff = ThemeManager.getGlassMode(this@MainActivity) == ThemeManager.GLASS_OFF
            holder.row.gravity = if (m.isMe) Gravity.END else Gravity.START
            holder.bubble.background = makeBorderDrawable(
                if (glassOff) ThemeManager.cardFallbackBg(this@MainActivity) else Color.TRANSPARENT,
                if (m.isMe) ThemeManager.accentColor(this@MainActivity) else ThemeManager.borderColor(this@MainActivity),
                dp(18).toFloat()
            )
            holder.bodyTv.text = m.text
            holder.bodyTv.setTextColor(ThemeManager.textPrimary(this@MainActivity))
            holder.bodyTv.maxWidth = (resources.displayMetrics.widthPixels * 0.76f).toInt()
            holder.metaTv.text = "${fmt.format(Date(m.createdAt * 1000L))} 🔒"
            holder.metaTv.setTextColor(ThemeManager.accentSoft(this@MainActivity))
        }
    }

    // =========================================================
    // UI HELPERS
    // =========================================================
    private fun makeSectionLabel(txt: String): TextView = TextView(this).apply {
        text = txt.uppercase()
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(ThemeManager.accentSoft(this@MainActivity))
        setPadding(0, dp(2), 0, dp(6))
    }

    private fun makePillButton(txt: String, filled: Boolean, onClick: () -> Unit): Button = Button(this).apply {
        text = txt
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setTypeface(null, Typeface.BOLD)
        setPadding(dp(12), 0, dp(12), 0)
        val accent = ThemeManager.accentColor(this@MainActivity)
        setTextColor(if (filled) Color.BLACK else ThemeManager.textPrimary(this@MainActivity))
        background = makeBorderDrawable(
            if (filled) accent else Color.parseColor("#22FFFFFF"),
            accent,
            dp(20).toFloat()
        )
        setOnClickListener { onClick() }
    }

    private fun makeBorderDrawable(fillColor: Int, strokeColor: Int, radiusPx: Float): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(fillColor)
            setStroke(dp(1), strokeColor)
            cornerRadius = radiusPx
        }

    private fun copyToClipboard(label: String, text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun lp(w: Int, h: Int, top: Int = 0, bottom: Int = 0, right: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h).apply {
            topMargin = top
            bottomMargin = bottom
            rightMargin = right
        }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }
}
