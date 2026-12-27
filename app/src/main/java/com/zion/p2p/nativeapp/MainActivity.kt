package com.zion.p2p.nativeapp

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.TextWatcher
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import android.graphics.drawable.GradientDrawable
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern
import kotlin.math.max

class MainActivity : AppCompatActivity(), ZionMeshClient.MeshListener {

    private lateinit var db: ZionDbHelper
    private lateinit var mesh: ZionMeshClient
    private lateinit var glView: LiquidGlassSurfaceView
    private lateinit var rootFrame: FrameLayout

    // Screens
    private lateinit var loginOverlay: FrameLayout
    private lateinit var loginCard: LinearLayout
    private lateinit var loginTitle: TextView
    private lateinit var loginSub: TextView
    private lateinit var loginNickInput: EditText
    private lateinit var loginSeedInput: EditText
    private lateinit var loginSubmitBtn: TextView

    private lateinit var loginWrap: LinearLayout
    private lateinit var chatsScreen: LinearLayout
    private lateinit var chatsTopBar: LinearLayout
    private lateinit var myAvatarBtn: TextView
    private lateinit var chatsTitle: TextView
    private lateinit var chatsSub: TextView
    private lateinit var btnProfile: TextView
    private lateinit var btnSettings: TextView
    private lateinit var searchBarWrap: LinearLayout
    private lateinit var searchIconTv: TextView
    private lateinit var searchInput: EditText
    private lateinit var btnPasteInvite: TextView
    private lateinit var btnClearSearch: TextView
    private lateinit var searchResultsBox: LinearLayout
    private lateinit var emptyChatsScroll: ScrollView
    private lateinit var emptyChatsPanel: LinearLayout
    private lateinit var chatsRecycler: RecyclerView
    private lateinit var chatListAdapter: ChatListAdapter
    private var topInsetPx: Int = 0
    private var bottomInsetPx: Int = 0
    private var imeBottomPx: Int = 0
    private var lastFps: Int = 60

    private lateinit var activeChatScreen: LinearLayout
    private lateinit var chatHeader: LinearLayout
    private lateinit var btnBack: TextView
    private lateinit var chatHeaderAvatar: TextView
    private lateinit var chatHeaderName: TextView
    private lateinit var chatHeaderSub: TextView
    private lateinit var btnChatE2ee: TextView
    private lateinit var btnChatSearch: TextView
    private lateinit var btnChatDelete: TextView
    private lateinit var chatSearchBar: LinearLayout
    private lateinit var chatSearchInput: EditText
    private lateinit var btnChatSearchClose: TextView

    private lateinit var msgContainer: FrameLayout
    private lateinit var msgRecycler: RecyclerView
    private lateinit var msgAdapter: MessageAdapter
    private lateinit var btnScrollBottom: TextView

    // Reply quote bar above composer
    private lateinit var replyBar: LinearLayout
    private lateinit var replyBarAccent: View
    private lateinit var replyBarSender: TextView
    private lateinit var replyBarPreview: TextView
    private lateinit var btnReplyCancel: TextView

    // Composer & Voice Recording bar
    private lateinit var composerBar: LinearLayout
    private lateinit var btnAttach: TextView
    private lateinit var msgInput: EditText
    private lateinit var btnSend: TextView
    private lateinit var btnVoice: TextView
    private lateinit var btnCircle: TextView

    private lateinit var voiceRecordBar: LinearLayout
    private lateinit var voiceRecTimer: TextView
    private lateinit var voiceRecWaveform: WaveformView
    private lateinit var btnVoiceCancel: TextView
    private lateinit var btnVoiceSend: TextView

    // Overlays
    private var settingsSheet: FrameLayout? = null
    private var actionSheet: FrameLayout? = null
    private var circleRecorderOverlay: CircleRecorderOverlay? = null
    private var mediaViewerOverlay: FrameLayout? = null

    private var myPrivHex = ""
    private var myPubHex = ""
    private var myNick = "@neo"
    private var mySeed = ""
    private var activePeerPub: String? = null
    private var currentRelayCount = 0
    private var chatSearchQuery: String = ""
    private var pendingReplySender: String? = null
    private var pendingReplyPreview: String? = null

    // Voice playback state
    private var voicePlayer: MediaPlayer? = null
    private var playingVoiceId: String? = null
    private var playingVoiceProgress: Float = 0f

    // Voice recording state
    private var voiceRecorder: MediaRecorder? = null
    private var voiceRecordFile: File? = null
    private var voiceRecordStartMs = 0L
    private val voiceRecordSamples = mutableListOf<Int>()
    private var isRecordingVoice = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private val voicePlayTicker = object : Runnable {
        override fun run() {
            val mp = voicePlayer
            val pid = playingVoiceId
            if (mp != null && pid != null && mp.isPlaying) {
                val dur = mp.duration.coerceAtLeast(1)
                playingVoiceProgress = (mp.currentPosition.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                msgAdapter.updateVoiceProgress(pid, playingVoiceProgress)
                uiHandler.postDelayed(this, 60L)
            }
        }
    }

    private val voiceRecTicker = object : Runnable {
        override fun run() {
            if (!isRecordingVoice) return
            val elapsed = System.currentTimeMillis() - voiceRecordStartMs
            val sec = (elapsed / 1000L).toInt()
            voiceRecTimer.text = String.format("● 0:%02d", sec)
            val amp = try { voiceRecorder?.maxAmplitude ?: 0 } catch (_: Exception) { 0 }
            val norm = ((amp / 220f).toInt()).coerceIn(16, 100)
            voiceRecordSamples.add(norm)
            val tail = if (voiceRecordSamples.size > 24) voiceRecordSamples.takeLast(24) else voiceRecordSamples
            voiceRecWaveform.configure(tail, ThemeManager.accentColor(this@MainActivity), Color.parseColor("#44FFFFFF"), 1f)
            if (elapsed >= 120_000L) {
                stopAndSendVoiceRecording()
            } else {
                uiHandler.postDelayed(this, 100L)
            }
        }
    }

    // Activity Result launchers
    private var pendingPermAction: (() -> Unit)? = null
    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
        val allGranted = grants.values.all { it }
        val act = pendingPermAction
        pendingPermAction = null
        if (allGranted) {
            act?.invoke()
        } else if (act != null) {
            Toast.makeText(this, "Нужно разрешение для этой функции", Toast.LENGTH_SHORT).show()
        }
    }

    private val pickImageLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) handlePickedImage(uri)
    }

    private val pickVideoLauncher = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) handlePickedVideo(uri)
    }

    private val density by lazy { resources.displayMetrics.density }
    private fun dp(v: Int): Int = (v * density).toInt()
    private fun dpf(v: Float): Float = v * density

    private val urlPattern: Pattern = Pattern.compile(
        "(zion://add/[A-Za-z0-9+/=_-]+)|(https?://[^\\s<>\"']+)|((?:www\\.|t\\.me/|youtu\\.be/|youtube\\.com/)[^\\s<>\"']+)",
        Pattern.CASE_INSENSITIVE
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        ZionNotifier.ensureChannels(this)
        db = ZionDbHelper(this)
        mesh = ZionMeshClient(this, db, this)

        rootFrame = FrameLayout(this)
        glView = LiquidGlassSurfaceView(this).apply {
            onFpsUpdate = { fps ->
                lastFps = fps
                updateHeaderSubtitle()
            }
        }
        rootFrame.addView(glView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        buildChatsScreen()
        buildActiveChatScreen()
        buildLoginOverlay()

        rootFrame.addView(chatsScreen, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        rootFrame.addView(activeChatScreen, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        rootFrame.addView(loginOverlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val splash = SplashOverlayView(this, ThemeManager.isFelix(this)) {
            rootFrame.post {
                for (i in rootFrame.childCount - 1 downTo 0) {
                    if (rootFrame.getChildAt(i) is SplashOverlayView) {
                        rootFrame.removeViewAt(i)
                    }
                }
            }
        }
        rootFrame.addView(splash, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        setContentView(rootFrame)

        ViewCompat.setOnApplyWindowInsetsListener(rootFrame) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            topInsetPx = sysBars.top
            bottomInsetPx = sysBars.bottom
            imeBottomPx = ime.bottom
            applySystemInsets()
            insets
        }
        ViewCompat.requestApplyInsets(rootFrame)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    mediaViewerOverlay != null -> closeMediaViewer()
                    circleRecorderOverlay != null -> closeCircleRecorder()
                    actionSheet != null -> closeActionSheet()
                    settingsSheet != null -> closeSettingsSheet()
                    isRecordingVoice -> cancelVoiceRecording()
                    chatSearchBar.visibility == View.VISIBLE -> closeChatSearch()
                    activePeerPub != null -> closeActiveChat()
                    else -> finish()
                }
            }
        })

        applyThemeAndGlass()
        loadSavedIdentityOrShowLogin()
        handleNotificationIntent(intent)

        rootFrame.viewTreeObserver.addOnGlobalLayoutListener(ViewTreeObserver.OnGlobalLayoutListener {
            syncGlassQuads()
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val peerPub = intent?.getStringExtra(ZionNotifier.EXTRA_OPEN_PEER_PUB) ?: return
        if (peerPub.length == 64 && myPrivHex.length == 64) {
            val chat = db.getChat(peerPub) ?: return
            openChat(chat)
        }
    }

    override fun onResume() {
        super.onResume()
        mesh.isAppForeground = true
        activePeerPub?.let { ZionNotifier.cancelForPeer(this, it) }
        glView.onResume()
    }

    override fun onPause() {
        super.onPause()
        mesh.isAppForeground = false
        stopVoicePlayback()
        if (isRecordingVoice) cancelVoiceRecording()
        glView.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        stopVoicePlayback()
        mesh.stop()
    }

    private fun statusBarHeight(): Int {
        if (topInsetPx > 0) return topInsetPx
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(28)
    }

    private fun applySystemInsets() {
        val topPad = topInsetPx + dp(6)
        val navPad = bottomInsetPx
        val kbPad = max(bottomInsetPx, imeBottomPx)

        chatsTopBar.setPadding(dp(16), topPad, dp(12), dp(8))
        chatHeader.setPadding(dp(10), topPad, dp(10), dp(8))
        composerBar.setPadding(dp(8), dp(8), dp(8), kbPad + dp(8))
        voiceRecordBar.setPadding(dp(10), dp(8), dp(10), kbPad + dp(8))
        chatsRecycler.setPadding(dp(12), dp(4), dp(12), navPad + dp(20))
        loginWrap.setPadding(dp(24), topInsetPx + dp(34), dp(24), kbPad + dp(28))
        rootFrame.post { syncGlassQuads() }
    }

    private fun applyCursorTint(editText: EditText, color: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val d = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setSize(dp(2), dp(20))
                cornerRadius = dpf(1f)
                setColor(color)
            }
            editText.textCursorDrawable = d
        }
    }

    private fun haptic(v: View = rootFrame) {
        try { v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) } catch (_: Exception) {}
    }

    // ==================== LOGIN SCREEN ====================
    private fun buildLoginOverlay() {
        loginOverlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#DD020704"))
            visibility = View.GONE
        }
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        loginWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(40), dp(24), dp(36))
        }
        val wrap = loginWrap
        loginTitle = TextView(this).apply {
            text = "ZION // P2P"
            textSize = 28f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        loginSub = TextView(this).apply {
            text = "Нативный OpenGL ES 60 FPS · SQLite · E2EE"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.CENTER
        }
        wrap.addView(loginTitle)
        wrap.addView(loginSub, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
            bottomMargin = dp(24)
        })

        loginCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(20))
        }
        loginNickInput = EditText(this).apply {
            hint = "Твой ник (например @neo)"
            setText("@neo")
            textSize = 15f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            isSingleLine = true
        }
        loginSeedInput = EditText(this).apply {
            hint = "Вставь 12 слов для входа (или оставь пустым для нового ключа)"
            textSize = 14f
            setPadding(dp(14), dp(12), dp(14), dp(12))
            minLines = 3
            maxLines = 4
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        loginSubmitBtn = TextView(this).apply {
            text = "ВОЙТИ / СОЗДАТЬ КЛЮЧ"
            textSize = 14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener {
                val rawNick = loginNickInput.text.toString().trim().ifBlank { "@neo" }
                val nick = if (rawNick.startsWith("@")) rawNick else "@$rawNick"
                val rawSeed = loginSeedInput.text.toString().trim().lowercase()
                val seed = if (rawSeed.isBlank()) ZionCrypto.generateSeed12() else rawSeed
                val id = ZionCrypto.deriveIdentityFromSeed(seed)
                saveIdentity(id.privHex, id.pubHex, nick, seed)
                loginOverlay.visibility = View.GONE
                startMeshSession()
            }
        }

        loginCard.addView(loginNickInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(12)
        })
        loginCard.addView(loginSeedInput, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(16)
        })
        loginCard.addView(loginSubmitBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        wrap.addView(loginCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        scroll.addView(wrap)
        loginOverlay.addView(scroll)
    }

    // ==================== CHATS LIST SCREEN (1:1 ORIGINAL HTML DESIGN) ====================
    private fun updateHeaderSubtitle() {
        val tag = if (myPubHex.length >= 4) myPubHex.take(4).uppercase() else "ZION"
        chatsSub.text = "P2P · $tag · MESH:$currentRelayCount/4 · $lastFps FPS"
    }

    private fun buildChatsScreen() {
        chatsScreen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            isFocusableInTouchMode = true
        }

        // Top Bar: [Glowing Avatar Sphere] [@neo ● / P2P · TAG · MESH]   [⊞] [☰]
        chatsTopBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        myAvatarBtn = TextView(this).apply {
            text = "N"
            textSize = 16f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            setOnClickListener { openSettingsSheet() }
        }
        val brandCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
            setOnClickListener { openSettingsSheet() }
        }
        chatsTitle = TextView(this).apply {
            text = "@neo ●"
            textSize = 15.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        chatsSub = TextView(this).apply {
            text = "P2P · ZION · MESH:0/4"
            textSize = 10.5f
            typeface = Typeface.MONOSPACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        brandCol.addView(chatsTitle)
        brandCol.addView(chatsSub)

        btnProfile = TextView(this).apply {
            text = "⊞"
            textSize = 17f
            gravity = Gravity.CENTER
            setOnClickListener { openSettingsSheet() }
        }
        btnSettings = TextView(this).apply {
            text = "☰"
            textSize = 17f
            gravity = Gravity.CENTER
            setOnClickListener { openSettingsSheet() }
        }

        chatsTopBar.addView(myAvatarBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
        chatsTopBar.addView(brandCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        chatsTopBar.addView(btnProfile, LinearLayout.LayoutParams(dp(38), dp(38)).apply { rightMargin = dp(6) })
        chatsTopBar.addView(btnSettings, LinearLayout.LayoutParams(dp(38), dp(38)))
        chatsScreen.addView(chatsTopBar)

        // Search pill matching dht-search-input: [🔍] [Ник, Nick#TAG или zion://add/...] [📋] [✕]
        searchBarWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(2), dp(10), dp(2))
        }
        searchIconTv = TextView(this).apply {
            text = "🔍"
            textSize = 14f
            setPadding(0, 0, dp(8), 0)
        }
        searchInput = EditText(this).apply {
            hint = "Ник, Nick#TAG или zion://add/..."
            textSize = 13.5f
            background = null
            setPadding(0, dp(10), dp(6), dp(10))
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    val q = s?.toString()?.trim() ?: ""
                    btnClearSearch.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                    updateSearchResults(q)
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        btnPasteInvite = TextView(this).apply {
            text = "📋"
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setOnClickListener {
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = cm.primaryClip?.getItemAt(0)?.coerceToText(this@MainActivity)?.toString()?.trim()
                if (!clip.isNullOrBlank()) {
                    searchInput.setText(clip)
                    searchInput.setSelection(clip.length)
                } else {
                    Toast.makeText(this@MainActivity, "Буфер обмена пуст", Toast.LENGTH_SHORT).show()
                }
            }
        }
        btnClearSearch = TextView(this).apply {
            text = "✕"
            textSize = 14f
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(dp(6), dp(6), dp(4), dp(6))
            setOnClickListener { searchInput.setText("") }
        }
        searchBarWrap.addView(searchIconTv)
        searchBarWrap.addView(searchInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        searchBarWrap.addView(btnPasteInvite)
        searchBarWrap.addView(btnClearSearch)

        chatsScreen.addView(searchBarWrap, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(12); rightMargin = dp(12); topMargin = dp(10); bottomMargin = dp(6)
        })

        searchResultsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), 0, dp(14), dp(6))
        }
        chatsScreen.addView(searchResultsBox)

        chatListAdapter = ChatListAdapter(
            onClick = { chat -> openChat(chat) },
            onLongClick = { chat -> haptic(); openChatActionSheet(chat) }
        )
        chatsRecycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = chatListAdapter
            clipToPadding = false
            setPadding(dp(12), dp(6), dp(12), dp(24))
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) { syncGlassQuads() }
            })
        }
        emptyChatsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(14), dp(6), dp(14), dp(16))
        }
        val listFrame = FrameLayout(this)
        listFrame.addView(chatsRecycler, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        emptyChatsScroll = ScrollView(this).apply {
            visibility = View.GONE
            addView(emptyChatsPanel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        listFrame.addView(emptyChatsScroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        chatsScreen.addView(listFrame, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    // ==================== ACTIVE CHAT SCREEN ====================
    private fun buildActiveChatScreen() {
        activeChatScreen = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        chatHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), statusBarHeight() + dp(8), dp(10), dp(10))
        }
        btnBack = TextView(this).apply {
            text = "←"
            textSize = 20f
            gravity = Gravity.CENTER
            setOnClickListener { closeActiveChat() }
        }
        chatHeaderAvatar = TextView(this).apply {
            text = "Z"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(6), 0)
        }
        chatHeaderName = TextView(this).apply {
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        chatHeaderSub = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        titleCol.addView(chatHeaderName)
        titleCol.addView(chatHeaderSub)

        btnChatE2ee = TextView(this).apply {
            text = "🔒 E2EE"
            textSize = 10.5f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(6))
            setOnClickListener {
                val peer = activePeerPub ?: return@setOnClickListener
                Toast.makeText(this@MainActivity, "AES-256-GCM · ECDH #${peer.take(8).uppercase()}", Toast.LENGTH_SHORT).show()
            }
        }
        btnChatSearch = TextView(this).apply {
            text = "🔍"
            textSize = 15f
            gravity = Gravity.CENTER
            setOnClickListener { toggleChatSearch() }
        }
        btnChatDelete = TextView(this).apply {
            text = "🗑"
            textSize = 15f
            gravity = Gravity.CENTER
            setOnClickListener {
                val peer = activePeerPub ?: return@setOnClickListener
                val chat = db.getChat(peer) ?: return@setOnClickListener
                openChatActionSheet(chat)
            }
        }

        chatHeader.addView(btnBack, LinearLayout.LayoutParams(dp(36), dp(36)))
        chatHeader.addView(chatHeaderAvatar, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(4) })
        chatHeader.addView(titleCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        chatHeader.addView(btnChatE2ee, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(5) })
        chatHeader.addView(btnChatSearch, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(5) })
        chatHeader.addView(btnChatDelete, LinearLayout.LayoutParams(dp(34), dp(34)))
        activeChatScreen.addView(chatHeader)

        // In-chat search bar (hidden by default)
        chatSearchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(4), dp(12), dp(6))
            visibility = View.GONE
        }
        chatSearchInput = EditText(this).apply {
            hint = "Поиск в этом чате..."
            textSize = 14f
            setPadding(dp(14), dp(8), dp(14), dp(8))
            isSingleLine = true
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    chatSearchQuery = s?.toString()?.trim() ?: ""
                    reloadActiveChat(scrollBottom = false)
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        btnChatSearchClose = TextView(this).apply {
            text = "✕"
            textSize = 16f
            gravity = Gravity.CENTER
            setOnClickListener { closeChatSearch() }
        }
        chatSearchBar.addView(chatSearchInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        chatSearchBar.addView(btnChatSearchClose, LinearLayout.LayoutParams(dp(36), dp(36)))
        activeChatScreen.addView(chatSearchBar)

        // Messages container + Scroll-to-bottom FAB
        msgContainer = FrameLayout(this)
        msgAdapter = MessageAdapter(
            onVoiceToggle = { msg -> toggleVoicePlayback(msg) },
            onVoiceSeek = { msg, prog -> seekVoicePlayback(msg, prog) },
            onMediaClick = { msg -> openMediaViewer(msg) },
            onReactionTap = { msg, emoji ->
                haptic()
                activePeerPub?.let { mesh.sendReaction(it, msg.eventId, emoji) }
            },
            onLongClick = { msg -> haptic(); openMessageActionSheet(msg) }
        )
        msgRecycler = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity).apply { stackFromEnd = true }
            adapter = msgAdapter
            clipToPadding = false
            setPadding(dp(10), dp(8), dp(10), dp(10))
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    syncGlassQuads()
                    val lm = rv.layoutManager as? LinearLayoutManager ?: return
                    val lastVis = lm.findLastVisibleItemPosition()
                    val total = msgAdapter.itemCount
                    btnScrollBottom.visibility = if (total > 4 && lastVis < total - 2) View.VISIBLE else View.GONE
                }
            })
        }
        btnScrollBottom = TextView(this).apply {
            text = "↓"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            visibility = View.GONE
            setOnClickListener {
                val cnt = msgAdapter.itemCount
                if (cnt > 0) msgRecycler.smoothScrollToPosition(cnt - 1)
            }
        }
        msgContainer.addView(msgRecycler, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        msgContainer.addView(btnScrollBottom, FrameLayout.LayoutParams(dp(42), dp(42), Gravity.BOTTOM or Gravity.END).apply {
            rightMargin = dp(14)
            bottomMargin = dp(12)
        })
        activeChatScreen.addView(msgContainer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // Reply quote bar above composer
        replyBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(10), dp(8))
            visibility = View.GONE
        }
        replyBarAccent = View(this)
        val replyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(8), 0)
        }
        replyBarSender = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        replyBarPreview = TextView(this).apply {
            textSize = 12.5f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        replyCol.addView(replyBarSender)
        replyCol.addView(replyBarPreview)
        btnReplyCancel = TextView(this).apply {
            text = "✕"
            textSize = 16f
            gravity = Gravity.CENTER
            setOnClickListener { clearReply() }
        }
        replyBar.addView(replyBarAccent, LinearLayout.LayoutParams(dp(3), dp(32)))
        replyBar.addView(replyCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        replyBar.addView(btnReplyCancel, LinearLayout.LayoutParams(dp(34), dp(34)))
        activeChatScreen.addView(replyBar)

        // Composer bar (Telegram style: + | input | circle + mic OR send)
        composerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(14))
        }
        btnAttach = TextView(this).apply {
            text = "+"
            textSize = 24f
            gravity = Gravity.CENTER
            setOnClickListener { openAttachSheet() }
        }
        msgInput = EditText(this).apply {
            hint = "Сообщение (E2EE)..."
            textSize = 15f
            setPadding(dp(16), dp(10), dp(16), dp(10))
            maxLines = 4
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    updateComposerButtons()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        btnCircle = TextView(this).apply {
            text = "●"
            textSize = 18f
            gravity = Gravity.CENTER
            setOnClickListener { haptic(it); requestCircleRecording() }
        }
        btnVoice = TextView(this).apply {
            text = "🎤"
            textSize = 18f
            gravity = Gravity.CENTER
            setOnClickListener { haptic(it); requestVoiceRecording() }
        }
        btnSend = TextView(this).apply {
            text = "➤"
            textSize = 18f
            gravity = Gravity.CENTER
            visibility = View.GONE
            setOnClickListener {
                val peer = activePeerPub ?: return@setOnClickListener
                val text = msgInput.text.toString().trim()
                if (text.isNotEmpty()) {
                    msgInput.setText("")
                    val rs = pendingReplySender
                    val rp = pendingReplyPreview
                    clearReply()
                    mesh.sendText(peer, text, rs, rp)
                }
            }
        }

        composerBar.addView(btnAttach, LinearLayout.LayoutParams(dp(40), dp(40)).apply { rightMargin = dp(6) })
        composerBar.addView(msgInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        composerBar.addView(btnCircle, LinearLayout.LayoutParams(dp(40), dp(40)).apply { leftMargin = dp(6) })
        composerBar.addView(btnVoice, LinearLayout.LayoutParams(dp(42), dp(42)).apply { leftMargin = dp(6) })
        composerBar.addView(btnSend, LinearLayout.LayoutParams(dp(44), dp(44)).apply { leftMargin = dp(6) })
        activeChatScreen.addView(composerBar)

        // Voice Recording bar
        voiceRecordBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(14))
            visibility = View.GONE
        }
        btnVoiceCancel = TextView(this).apply {
            text = "✕"
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = ThemeManager.circleDrawable(Color.parseColor("#66FF5277"))
            setOnClickListener { cancelVoiceRecording() }
        }
        voiceRecTimer = TextView(this).apply {
            text = "● 0:00"
            textSize = 14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.parseColor("#FF5277"))
            setPadding(dp(10), 0, dp(10), 0)
        }
        voiceRecWaveform = WaveformView(this)
        btnVoiceSend = TextView(this).apply {
            text = "➤"
            textSize = 18f
            gravity = Gravity.CENTER
            setOnClickListener { haptic(it); stopAndSendVoiceRecording() }
        }
        voiceRecordBar.addView(btnVoiceCancel, LinearLayout.LayoutParams(dp(40), dp(40)))
        voiceRecordBar.addView(voiceRecTimer, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        voiceRecordBar.addView(voiceRecWaveform, LinearLayout.LayoutParams(0, dp(34), 1f).apply { rightMargin = dp(8) })
        voiceRecordBar.addView(btnVoiceSend, LinearLayout.LayoutParams(dp(44), dp(44)))
        activeChatScreen.addView(voiceRecordBar)
    }

    private fun toggleChatSearch() {
        if (chatSearchBar.visibility == View.VISIBLE) {
            closeChatSearch()
        } else {
            chatSearchBar.visibility = View.VISIBLE
            chatSearchInput.requestFocus()
            syncGlassQuads()
        }
    }

    private fun closeChatSearch() {
        chatSearchQuery = ""
        chatSearchInput.setText("")
        chatSearchBar.visibility = View.GONE
        reloadActiveChat(scrollBottom = false)
    }

    private fun startReplyTo(msg: MessageEntity) {
        val peerName = activePeerPub?.let { db.getChat(it)?.name } ?: "Собеседник"
        pendingReplySender = if (msg.fromMe) myNick else peerName
        pendingReplyPreview = db.previewForMessage(msg).take(80)
        replyBarSender.text = "Ответ для ${pendingReplySender}"
        replyBarPreview.text = pendingReplyPreview
        replyBar.visibility = View.VISIBLE
        msgInput.requestFocus()
        syncGlassQuads()
    }

    private fun clearReply() {
        pendingReplySender = null
        pendingReplyPreview = null
        replyBar.visibility = View.GONE
        syncGlassQuads()
    }

    private fun updateComposerButtons() {
        val hasText = msgInput.text.toString().trim().isNotEmpty()
        btnSend.visibility = if (hasText) View.VISIBLE else View.GONE
        btnVoice.visibility = if (hasText) View.GONE else View.VISIBLE
        btnCircle.visibility = if (hasText) View.GONE else View.VISIBLE
        syncGlassQuads()
    }

    // ==================== CLICKABLE LINKS BUILDER ====================
    private fun buildLinkifiedText(raw: String, accentColor: Int): CharSequence {
        val matcher = urlPattern.matcher(raw)
        if (!matcher.find()) return raw
        val ss = SpannableString(raw)
        matcher.reset()
        while (matcher.find()) {
            val start = matcher.start()
            val end = matcher.end()
            val matched = raw.substring(start, end)
            val span = object : ClickableSpan() {
                override fun onClick(widget: View) {
                    handleLinkClick(matched)
                }
                override fun updateDrawState(ds: TextPaint) {
                    ds.color = accentColor
                    ds.isUnderlineText = true
                }
            }
            ss.setSpan(span, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return ss
    }

    private fun handleLinkClick(rawUrl: String) {
        if (rawUrl.startsWith("zion://add/", ignoreCase = true)) {
            val parsed = ZionCrypto.parseInviteCode(rawUrl)
            if (parsed != null) {
                val (invNick, invPub) = parsed
                val existing = db.getChat(invPub)
                val chat = existing ?: ChatEntity(
                    invPub,
                    invNick.removePrefix("@"),
                    "$invNick#${invPub.take(4).uppercase()}",
                    "",
                    System.currentTimeMillis() / 1000L,
                    0
                ).also { db.upsertChat(it) }
                Toast.makeText(this, "Открыт контакт $invNick", Toast.LENGTH_SHORT).show()
                openChat(chat)
                return
            }
        }
        val fixedUrl = if (rawUrl.startsWith("http://", true) || rawUrl.startsWith("https://", true)) {
            rawUrl
        } else {
            "https://$rawUrl"
        }
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(fixedUrl))
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show()
        }
    }

    // ==================== THEME APPLICATION (ZERO GREEN LEAKS!) ====================
    private fun applyThemeAndGlass() {
        val isFelix = ThemeManager.isFelix(this)
        val wp = ThemeManager.getWallpaper(this)
        val glass = ThemeManager.getGlassMode(this)
        val showBorders = ThemeManager.showBubbleBorders(this)
        val accent = ThemeManager.accentColor(this)
        val soft = ThemeManager.accentSoft(this)
        val primary = ThemeManager.textPrimary(this)
        val hint = ThemeManager.textHint(this)
        val onAccent = ThemeManager.onAccentText(this)
        val border = ThemeManager.borderColor(this)
        val subtle = ThemeManager.subtleStroke(this)
        val fallbackBg = ThemeManager.cardFallbackBg(this)

        glView.setThemeAndWallpaper(isFelix, wp, glass, showBorders)

        // Login screen
        loginOverlay.setBackgroundColor(if (isFelix) Color.parseColor("#E816071E") else Color.parseColor("#E8020804"))
        loginTitle.setTextColor(accent)
        loginSub.setTextColor(soft)
        loginCard.background = ThemeManager.pillDrawable(fallbackBg, border, dp(1), dpf(24f))
        loginNickInput.setTextColor(primary)
        loginNickInput.setHintTextColor(hint)
        loginNickInput.background = ThemeManager.pillDrawable(Color.parseColor("#40000000"), subtle, dp(1), dpf(14f))
        loginSeedInput.setTextColor(primary)
        loginSeedInput.setHintTextColor(hint)
        loginSeedInput.background = ThemeManager.pillDrawable(Color.parseColor("#40000000"), subtle, dp(1), dpf(14f))
        loginSubmitBtn.setTextColor(onAccent)
        loginSubmitBtn.background = ThemeManager.pillDrawable(accent, radiusPx = dpf(16f))

        val iconSquareFill = if (isFelix) Color.parseColor("#22FF7AC8") else Color.parseColor("#1800FF41")
        val sphereFill = if (isFelix) Color.parseColor("#CC1B0A24") else Color.parseColor("#CC031408")

        // Chats list screen (1:1 original HTML styling)
        myAvatarBtn.setTextColor(accent)
        myAvatarBtn.background = ThemeManager.circleDrawable(sphereFill, accent, dp(2))
        chatsTitle.setTextColor(accent)
        btnProfile.setTextColor(accent)
        btnProfile.background = ThemeManager.pillDrawable(iconSquareFill, subtle, dp(1), dpf(10f))
        btnSettings.setTextColor(accent)
        btnSettings.background = ThemeManager.pillDrawable(iconSquareFill, subtle, dp(1), dpf(10f))

        searchIconTv.setTextColor(soft)
        searchInput.setTextColor(primary)
        searchInput.setHintTextColor(hint)
        btnPasteInvite.setTextColor(soft)
        btnClearSearch.setTextColor(soft)
        searchBarWrap.background = ThemeManager.pillDrawable(
            if (glass == ThemeManager.GLASS_OFF) fallbackBg else Color.parseColor("#22000000"),
            subtle, dp(1), dpf(24f)
        )

        // Active chat header & search & scroll FAB
        btnBack.setTextColor(accent)
        btnBack.background = null
        chatHeaderAvatar.setTextColor(accent)
        chatHeaderAvatar.background = ThemeManager.circleDrawable(sphereFill, accent, dp(2))
        chatHeaderName.setTextColor(accent)
        chatHeaderSub.setTextColor(soft)
        btnChatE2ee.setTextColor(accent)
        btnChatE2ee.background = ThemeManager.pillDrawable(iconSquareFill, subtle, dp(1), dpf(16f))
        btnChatSearch.setTextColor(accent)
        btnChatSearch.background = ThemeManager.pillDrawable(iconSquareFill, subtle, dp(1), dpf(10f))
        btnChatDelete.setTextColor(ThemeManager.dangerColor())
        btnChatDelete.background = ThemeManager.pillDrawable(Color.parseColor("#22FF3B5C"), Color.parseColor("#66FF3B5C"), dp(1), dpf(10f))

        chatSearchInput.setTextColor(primary)
        chatSearchInput.setHintTextColor(hint)
        chatSearchInput.background = ThemeManager.pillDrawable(Color.parseColor("#55000000"), subtle, dp(1), dpf(18f))
        btnChatSearchClose.setTextColor(soft)
        btnChatSearchClose.background = ThemeManager.circleDrawable(Color.parseColor("#44000000"), subtle, dp(1))

        btnScrollBottom.setTextColor(onAccent)
        btnScrollBottom.background = ThemeManager.circleDrawable(accent)

        // Reply bar
        replyBar.setBackgroundColor(if (isFelix) Color.parseColor("#CC1E0B28") else Color.parseColor("#CC04140A"))
        replyBarAccent.setBackgroundColor(accent)
        replyBarSender.setTextColor(accent)
        replyBarPreview.setTextColor(primary)
        btnReplyCancel.setTextColor(soft)

        // Composer bar
        btnAttach.setTextColor(accent)
        btnAttach.background = ThemeManager.circleDrawable(Color.parseColor("#3A000000"), subtle, dp(1))
        msgInput.setTextColor(primary)
        msgInput.setHintTextColor(hint)
        msgInput.background = ThemeManager.pillDrawable(
            if (glass == ThemeManager.GLASS_OFF) fallbackBg else Color.parseColor("#22000000"),
            subtle, dp(1), dpf(22f)
        )
        btnCircle.setTextColor(accent)
        btnCircle.background = ThemeManager.circleDrawable(Color.parseColor("#3A000000"), subtle, dp(1))
        btnVoice.setTextColor(onAccent)
        btnVoice.background = ThemeManager.circleDrawable(accent)
        btnSend.setTextColor(onAccent)
        btnSend.background = ThemeManager.circleDrawable(accent)
        btnVoiceSend.setTextColor(onAccent)
        btnVoiceSend.background = ThemeManager.circleDrawable(accent)

        val glowColor = if (isFelix) Color.parseColor("#88FF7AC8") else Color.parseColor("#8800FF41")
        chatsTitle.setShadowLayer(dpf(6f), 0f, 0f, glowColor)
        loginTitle.setShadowLayer(dpf(8f), 0f, 0f, glowColor)
        chatHeaderName.setShadowLayer(dpf(4f), 0f, 0f, glowColor)
        chatsSub.setTextColor(soft)

        applyCursorTint(loginNickInput, accent)
        applyCursorTint(loginSeedInput, accent)
        applyCursorTint(searchInput, accent)
        applyCursorTint(chatSearchInput, accent)
        applyCursorTint(msgInput, accent)

        refreshEmptyChatsPanel()
        chatListAdapter.notifyDataSetChanged()
        msgAdapter.notifyDataSetChanged()
        rootFrame.post { syncGlassQuads() }
    }

    // ==================== VOICE RECORDING ====================
    private fun requestVoiceRecording() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startVoiceRecording()
        } else {
            pendingPermAction = { startVoiceRecording() }
            permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
        }
    }

    @Suppress("DEPRECATION")
    private fun startVoiceRecording() {
        if (isRecordingVoice || activePeerPub == null) return
        stopVoicePlayback()
        try {
            val file = ZionMediaStore.newTempFile(this, "vox", "m4a")
            val mr = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else MediaRecorder()
            mr.setAudioSource(MediaRecorder.AudioSource.MIC)
            mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            mr.setAudioEncodingBitRate(32_000)
            mr.setAudioSamplingRate(24_000)
            mr.setOutputFile(file.absolutePath)
            mr.prepare()
            mr.start()

            voiceRecorder = mr
            voiceRecordFile = file
            voiceRecordStartMs = System.currentTimeMillis()
            voiceRecordSamples.clear()
            isRecordingVoice = true

            composerBar.visibility = View.GONE
            voiceRecordBar.visibility = View.VISIBLE
            ZionMediaStore.playSfx(this, "record_start")
            uiHandler.post(voiceRecTicker)
            syncGlassQuads()
        } catch (_: Exception) {
            Toast.makeText(this, "Не удалось запустить запись", Toast.LENGTH_SHORT).show()
            cancelVoiceRecording()
        }
    }

    private fun stopAndSendVoiceRecording() {
        if (!isRecordingVoice) return
        val peer = activePeerPub
        val file = voiceRecordFile
        val elapsedSec = max(1, ((System.currentTimeMillis() - voiceRecordStartMs) / 1000L).toInt())
        val wf = if (voiceRecordSamples.isEmpty()) listOf(40, 65, 55, 80, 50, 70, 60, 45) else voiceRecordSamples.toList()
        isRecordingVoice = false
        uiHandler.removeCallbacks(voiceRecTicker)
        try { voiceRecorder?.stop() } catch (_: Exception) {}
        try { voiceRecorder?.release() } catch (_: Exception) {}
        voiceRecorder = null
        voiceRecordBar.visibility = View.GONE
        composerBar.visibility = View.VISIBLE
        ZionMediaStore.playSfx(this, "record_stop")
        syncGlassQuads()

        if (peer != null && file != null && file.exists() && file.length() > 512) {
            mesh.sendVoice(peer, file.absolutePath, elapsedSec, wf)
        }
    }

    private fun cancelVoiceRecording() {
        isRecordingVoice = false
        uiHandler.removeCallbacks(voiceRecTicker)
        try { voiceRecorder?.stop() } catch (_: Exception) {}
        try { voiceRecorder?.release() } catch (_: Exception) {}
        voiceRecorder = null
        try { voiceRecordFile?.delete() } catch (_: Exception) {}
        voiceRecordFile = null
        voiceRecordBar.visibility = View.GONE
        composerBar.visibility = View.VISIBLE
        syncGlassQuads()
    }

    // ==================== VOICE PLAYBACK ====================
    private fun toggleVoicePlayback(msg: MessageEntity) {
        val path = msg.mediaPath
        if (path.isNullOrBlank() || !File(path).exists()) {
            Toast.makeText(this, "Аудиофайл недоступен (старый формат)", Toast.LENGTH_SHORT).show()
            return
        }
        if (playingVoiceId == msg.id && voicePlayer != null) {
            if (voicePlayer!!.isPlaying) {
                voicePlayer!!.pause()
                uiHandler.removeCallbacks(voicePlayTicker)
                msgAdapter.setPlayingVoice(null, 0f)
                playingVoiceId = null
            } else {
                voicePlayer!!.start()
                uiHandler.post(voicePlayTicker)
                msgAdapter.setPlayingVoice(msg.id, playingVoiceProgress)
            }
            return
        }
        stopVoicePlayback()
        try {
            val mp = MediaPlayer()
            mp.setDataSource(path)
            mp.setOnPreparedListener {
                playingVoiceId = msg.id
                playingVoiceProgress = 0f
                it.start()
                msgAdapter.setPlayingVoice(msg.id, 0f)
                uiHandler.post(voicePlayTicker)
            }
            mp.setOnCompletionListener { stopVoicePlayback() }
            mp.setOnErrorListener { _, _, _ ->
                stopVoicePlayback()
                Toast.makeText(this, "Не удалось воспроизвести аудио", Toast.LENGTH_SHORT).show()
                true
            }
            mp.prepareAsync()
            voicePlayer = mp
        } catch (_: Exception) {
            stopVoicePlayback()
        }
    }

    private fun seekVoicePlayback(msg: MessageEntity, prog: Float) {
        val mp = voicePlayer ?: return
        if (playingVoiceId != msg.id) return
        try {
            val targetMs = (mp.duration * prog).toInt()
            mp.seekTo(targetMs)
            playingVoiceProgress = prog
            msgAdapter.updateVoiceProgress(msg.id, prog)
        } catch (_: Exception) {}
    }

    private fun stopVoicePlayback() {
        uiHandler.removeCallbacks(voicePlayTicker)
        try { voicePlayer?.stop() } catch (_: Exception) {}
        try { voicePlayer?.release() } catch (_: Exception) {}
        voicePlayer = null
        playingVoiceId = null
        playingVoiceProgress = 0f
        msgAdapter.setPlayingVoice(null, 0f)
    }

    // ==================== VIDEO CIRCLE RECORDING ====================
    private fun requestCircleRecording() {
        val camOk = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        val micOk = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (camOk && micOk) {
            openCircleRecorder()
        } else {
            pendingPermAction = { openCircleRecorder() }
            permLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
        }
    }

    private fun openCircleRecorder() {
        val peer = activePeerPub ?: return
        stopVoicePlayback()
        closeCircleRecorder()
        val overlay = CircleRecorderOverlay(
            context = this,
            onResult = { path, dur ->
                closeCircleRecorder()
                mesh.sendCircle(peer, path, dur)
            },
            onCancel = { closeCircleRecorder() }
        )
        circleRecorderOverlay = overlay
        rootFrame.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun closeCircleRecorder() {
        circleRecorderOverlay?.let { rootFrame.removeView(it) }
        circleRecorderOverlay = null
    }

    // ==================== MEDIA ATTACHMENTS (+ BUTTON) ====================
    private fun openAttachSheet() {
        closeActionSheet()
        val sheet = createBottomSheetContainer()
        val card = sheet.getChildAt(0) as LinearLayout
        val accent = ThemeManager.accentColor(this)
        val primary = ThemeManager.textPrimary(this)

        card.addView(TextView(this).apply {
            text = "ОТПРАВИТЬ МЕДИА (E2EE)"
            textSize = 13f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(accent)
            setPadding(dp(4), 0, 0, dp(12))
        })

        card.addView(makeSheetRow("📷 Фото из галереи", primary) {
            closeActionSheet()
            pickImageLauncher.launch("image/*")
        })
        card.addView(makeSheetRow("🎬 Видео из галереи (до 2.6 МБ)", primary) {
            closeActionSheet()
            pickVideoLauncher.launch("video/*")
        })
        card.addView(makeSheetRow("● Записать видеокружочек", accent) {
            closeActionSheet()
            requestCircleRecording()
        })

        actionSheet = sheet
        rootFrame.addView(sheet)
    }

    private fun handlePickedImage(uri: Uri) {
        val peer = activePeerPub ?: return
        Toast.makeText(this, "Сжимаю и шифрую фото...", Toast.LENGTH_SHORT).show()
        Thread {
            val path = ZionMediaStore.compressImageUriToFile(this, uri)
            runOnUiThread {
                if (path != null) {
                    mesh.sendMedia(peer, path, "image", "image/jpeg")
                } else {
                    Toast.makeText(this, "Не удалось открыть фото", Toast.LENGTH_SHORT).show()
                }
            }
        }.apply { isDaemon = true; start() }
    }

    private fun handlePickedVideo(uri: Uri) {
        val peer = activePeerPub ?: return
        Toast.makeText(this, "Подготавливаю видео...", Toast.LENGTH_SHORT).show()
        Thread {
            val (path, bytes) = ZionMediaStore.copyVideoUriToFile(this, uri)
            runOnUiThread {
                if (path != null) {
                    mesh.sendMedia(peer, path, "video", "video/mp4")
                } else {
                    val mb = bytes / (1024f * 1024f)
                    Toast.makeText(this, String.format("Видео слишком большое (%.1f МБ, лимит 2.6 МБ)", mb), Toast.LENGTH_LONG).show()
                }
            }
        }.apply { isDaemon = true; start() }
    }

    // ==================== FULLSCREEN PHOTO / VIDEO VIEWER ====================
    private fun openMediaViewer(msg: MessageEntity) {
        val path = msg.mediaPath ?: return
        if (!File(path).exists()) return
        closeMediaViewer()

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#EE040408"))
            isClickable = true
        }
        if (msg.mediaKind == "video") {
            val vv = VideoView(this).apply {
                setVideoPath(path)
                setOnPreparedListener { mp ->
                    mp.isLooping = true
                    start()
                }
            }
            overlay.addView(vv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        } else {
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(ZionMediaStore.getImageBitmap(path, 1600))
            }
            overlay.addView(iv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        val closeBtn = TextView(this).apply {
            text = "✕"
            textSize = 20f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = ThemeManager.circleDrawable(Color.parseColor("#88000000"))
            setOnClickListener { closeMediaViewer() }
        }
        overlay.addView(closeBtn, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.TOP or Gravity.END).apply {
            topMargin = statusBarHeight() + dp(12)
            rightMargin = dp(16)
        })
        overlay.setOnClickListener { closeMediaViewer() }

        mediaViewerOverlay = overlay
        rootFrame.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun closeMediaViewer() {
        mediaViewerOverlay?.let { rootFrame.removeView(it) }
        mediaViewerOverlay = null
    }

    // ==================== LONG-PRESS ACTION SHEETS (WITH REACTIONS + REPLY!) ====================
    private fun openMessageActionSheet(msg: MessageEntity) {
        closeActionSheet()
        val sheet = createBottomSheetContainer()
        val card = sheet.getChildAt(0) as LinearLayout
        val accent = ThemeManager.accentColor(this)
        val primary = ThemeManager.textPrimary(this)
        val danger = ThemeManager.dangerColor()

        // Quick Emoji Reaction strip!
        val rxRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(4), dp(4), dp(14))
        }
        val emojis = listOf("❤️", "🔥", "😂", "👍", "👀", "⚡")
        for (em in emojis) {
            val btn = TextView(this).apply {
                text = em
                textSize = 22f
                gravity = Gravity.CENTER
                background = ThemeManager.circleDrawable(
                    if (msg.reactions.contains(em)) ThemeManager.surfaceCard(this@MainActivity) else Color.parseColor("#24FFFFFF"),
                    if (msg.reactions.contains(em)) accent else Color.TRANSPARENT,
                    if (msg.reactions.contains(em)) dp(1) else 0
                )
                setOnClickListener {
                    haptic(it)
                    mesh.sendReaction(msg.chatPubkey, msg.eventId, em)
                    closeActionSheet()
                }
            }
            rxRow.addView(btn, LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                leftMargin = dp(4); rightMargin = dp(4)
            })
        }
        card.addView(rxRow)

        card.addView(makeSheetRow("↩ Ответить", accent) {
            closeActionSheet()
            startReplyTo(msg)
        })
        if (msg.type == "text" && msg.body.isNotBlank()) {
            card.addView(makeSheetRow("📋 Копировать текст", primary) {
                copyText(msg.body, "Текст скопирован")
                closeActionSheet()
            })
        }
        card.addView(makeSheetRow("🗑 Удалить у меня", primary) {
            db.deleteMessage(msg.eventId, msg.chatPubkey)
            reloadActiveChat(scrollBottom = false)
            reloadChatList()
            closeActionSheet()
        })
        if (msg.fromMe) {
            card.addView(makeSheetRow("🔥 Удалить у всех (E2EE)", danger) {
                mesh.sendDeleteForEveryone(msg.chatPubkey, msg.eventId)
                closeActionSheet()
            })
        }
        actionSheet = sheet
        rootFrame.addView(sheet)
    }

    private fun openChatActionSheet(chat: ChatEntity) {
        closeActionSheet()
        val sheet = createBottomSheetContainer()
        val card = sheet.getChildAt(0) as LinearLayout
        val accent = ThemeManager.accentColor(this)
        val primary = ThemeManager.textPrimary(this)
        val danger = ThemeManager.dangerColor()

        card.addView(TextView(this).apply {
            text = chat.name
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            setPadding(dp(4), 0, 0, dp(10))
        })
        card.addView(makeSheetRow("🧹 Очистить историю", primary) {
            db.clearChatMessages(chat.pubkey)
            reloadChatList()
            closeActionSheet()
        })
        card.addView(makeSheetRow("🗑 Удалить чат", danger) {
            db.deleteChat(chat.pubkey)
            reloadChatList()
            closeActionSheet()
        })
        actionSheet = sheet
        rootFrame.addView(sheet)
    }

    private fun createBottomSheetContainer(): FrameLayout {
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            setOnClickListener { closeActionSheet() }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(26))
            background = ThemeManager.pillDrawable(ThemeManager.drawerBg(this@MainActivity), ThemeManager.borderColor(this@MainActivity), dp(1), dpf(24f))
            isClickable = true
        }
        overlay.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        return overlay
    }

    private fun makeSheetRow(label: String, textColor: Int, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 15f
        setTextColor(textColor)
        setPadding(dp(14), dp(13), dp(14), dp(13))
        background = ThemeManager.pillDrawable(Color.parseColor("#24FFFFFF"), radiusPx = dpf(14f))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(8)
        }
        setOnClickListener { onClick() }
    }

    private fun closeActionSheet() {
        actionSheet?.let { rootFrame.removeView(it) }
        actionSheet = null
    }

    // ==================== FULL-SCREEN SLIDE-IN PROFILE & SETTINGS DRAWER (1:1 ORIGINAL HTML) ====================
    private fun openSettingsSheet() {
        closeSettingsSheet()
        val isFelix = ThemeManager.isFelix(this)
        val accent = ThemeManager.accentColor(this)
        val primary = ThemeManager.textPrimary(this)
        val soft = ThemeManager.accentSoft(this)
        val border = ThemeManager.borderColor(this)
        val subtle = ThemeManager.subtleStroke(this)
        val sphereFill = if (isFelix) Color.parseColor("#CC1B0A24") else Color.parseColor("#CC031408")
        val cardFill = if (isFelix) Color.parseColor("#441E0A28") else Color.parseColor("#48031208")
        val accentTint = if (isFelix) Color.parseColor("#26FF7AC8") else Color.parseColor("#2200FF41")

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#B8000000"))
            setOnClickListener { closeSettingsSheet() }
        }

        val drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ThemeManager.drawerBg(this@MainActivity))
            isClickable = true
        }

        // Sticky Drawer Header matching original HTML: [🛡 ПРОФИЛЬ И НАСТРОЙКИ]   [✕]
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), statusBarHeight() + dp(10), dp(14), dp(12))
            setBackgroundColor(if (isFelix) Color.parseColor("#66220B2E") else Color.parseColor("#6604160A"))
        }
        hdr.addView(TextView(this).apply {
            text = "🛡  ПРОФИЛЬ И НАСТРОЙКИ"
            textSize = 13f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(accent)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        hdr.addView(TextView(this).apply {
            text = "✕"
            textSize = 16f
            setTextColor(primary)
            gravity = Gravity.CENTER
            background = ThemeManager.circleDrawable(Color.parseColor("#20FFFFFF"), subtle, dp(1))
            setOnClickListener { closeSettingsSheet() }
        }, LinearLayout.LayoutParams(dp(34), dp(34)))
        drawer.addView(hdr)

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), bottomInsetPx + dp(28))
        }

        fun makeDrawerCard(): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = ThemeManager.pillDrawable(cardFill, subtle, dp(1), dpf(24f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(12)
            }
        }

        // ---- CARD 1: PROFILE IDENTITY + INVITE + 12 WORDS ----
        val profileCard = makeDrawerCard()
        val idRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        val bigAv = TextView(this).apply {
            text = myNick.removePrefix("@").firstOrNull()?.uppercase() ?: "N"
            textSize = 24f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(accent)
            gravity = Gravity.CENTER
            background = ThemeManager.circleDrawable(sphereFill, accent, dp(2))
        }
        val idCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
        }
        idCol.addView(TextView(this).apply {
            text = myNick
            textSize = 18f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(primary)
        })
        idCol.addView(TextView(this).apply {
            val tag = if (myPubHex.length >= 4) myPubHex.take(4).uppercase() else "ZION"
            text = "P2P · #$tag · MESH:$currentRelayCount/4 · $lastFps FPS"
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(soft)
        })
        idRow.addView(bigAv, LinearLayout.LayoutParams(dp(58), dp(58)))
        idRow.addView(idCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        profileCard.addView(idRow)

        val inviteBtn = TextView(this).apply {
            text = "📋  Скопировать мой инвайт (zion://)"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(primary)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = ThemeManager.pillDrawable(accentTint, border, dp(1), dpf(20f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
            setOnClickListener {
                copyText(ZionCrypto.buildInviteCode(myNick, myPubHex), "Инвайт скопирован!")
            }
        }
        profileCard.addView(inviteBtn)

        val seedBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ThemeManager.pillDrawable(Color.parseColor("#66000000"), subtle, dp(1), dpf(14f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(6)
            }
        }
        seedBox.addView(TextView(this).apply {
            text = mySeed.ifBlank { "—" }
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(primary)
        })
        seedBox.addView(TextView(this).apply {
            text = "Скопировать 12 слов"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(accent)
            setPadding(dp(10), dp(8), dp(10), dp(4))
            setOnClickListener { copyText(mySeed, "12 слов скопированы в буфер") }
        })

        val showSeedBtn = TextView(this).apply {
            text = "🔑  Показать 12 кодовых слов"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(soft)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = ThemeManager.pillDrawable(Color.parseColor("#18FFFFFF"), subtle, dp(1), dpf(20f))
            setOnClickListener {
                seedBox.visibility = if (seedBox.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            }
        }
        profileCard.addView(showSeedBtn)
        profileCard.addView(seedBox)
        content.addView(profileCard)

        // ---- CARD 2: THEME + LIQUID GLASS + TOGGLES ----
        val visualCard = makeDrawerCard()
        visualCard.addView(sectionLabel("ТЕМА ОФОРМЛЕНИЯ", soft).apply { setPadding(dp(2), 0, 0, dp(8)) })
        val themeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        themeRow.addView(makeChoicePill("Матрица 1", ThemeManager.getTheme(this) == ThemeManager.THEME_MATRIX) {
            ThemeManager.setTheme(this, ThemeManager.THEME_MATRIX)
            applyThemeAndGlass()
            openSettingsSheet()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })
        themeRow.addView(makeChoicePill("🌸 Феликс Kawaii", ThemeManager.getTheme(this) == ThemeManager.THEME_FELIX) {
            ThemeManager.setTheme(this, ThemeManager.THEME_FELIX)
            if (ThemeManager.getWallpaper(this) == "rain" || !ThemeManager.WALLPAPERS.any { it.id == ThemeManager.getWallpaper(this) && it.isFelix }) {
                ThemeManager.setWallpaper(this, "sakura")
            }
            applyThemeAndGlass()
            openSettingsSheet()
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        visualCard.addView(themeRow)

        visualCard.addView(sectionLabel("ЖИДКОЕ СТЕКЛО (OPENGL ES 2.0)", soft))
        val glassRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(
            ThemeManager.GLASS_ULTRA to "Ультра GL",
            ThemeManager.GLASS_ECO to "Эко",
            ThemeManager.GLASS_OFF to "Выкл"
        ).forEachIndexed { idx, (mode, label) ->
            glassRow.addView(makeChoicePill(label, ThemeManager.getGlassMode(this) == mode) {
                ThemeManager.setGlassMode(this, mode)
                applyThemeAndGlass()
                openSettingsSheet()
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < 2) rightMargin = dp(6)
            })
        }
        visualCard.addView(glassRow)

        visualCard.addView(sectionLabel("ВИД, ЗВУКИ И УВЕДОМЛЕНИЯ", soft))
        visualCard.addView(makeToggleRow("Контуры сообщений", ThemeManager.showBubbleBorders(this), primary, accent, subtle) { checked ->
            ThemeManager.setShowBubbleBorders(this, checked)
            applyThemeAndGlass()
            openSettingsSheet()
        })
        visualCard.addView(makeToggleRow("Звуки интерфейса", ThemeManager.isSfxEnabled(this), primary, accent, subtle) { checked ->
            ThemeManager.setSfxEnabled(this, checked)
            if (checked) ZionMediaStore.playSfx(this, "send")
            openSettingsSheet()
        })
        if (!ZionNotifier.hasPermission(this) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            visualCard.addView(makeSheetRow("🔔 Разрешить уведомления", accent) {
                permLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
                closeSettingsSheet()
            })
        }
        content.addView(visualCard)

        // ---- CARD 3: 3x4 VISUAL WALLPAPER PREVIEW GRID ----
        val wpCard = makeDrawerCard()
        wpCard.addView(sectionLabel("ОБОИ ЧАТА (ПРЕВЬЮ)", soft).apply { setPadding(dp(2), 0, 0, dp(8)) })
        val currentWp = ThemeManager.getWallpaper(this)
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ThemeManager.WALLPAPERS.chunked(3).forEach { chunk ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (i in 0 until 3) {
                if (i < chunk.size) {
                    val wp = chunk[i]
                    val active = currentWp == wp.id
                    val tile = buildWallpaperPreviewTile(wp, active, isFelix, accent, subtle) {
                        ThemeManager.setWallpaper(this, wp.id)
                        applyThemeAndGlass()
                        openSettingsSheet()
                    }
                    row.addView(tile, LinearLayout.LayoutParams(0, dp(112), 1f).apply {
                        if (i < 2) rightMargin = dp(8)
                    })
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(112), 1f))
                }
            }
            grid.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }
        wpCard.addView(grid)
        content.addView(wpCard)

        // ---- LOGOUT BUTTON ----
        content.addView(TextView(this).apply {
            text = "🚪  Выйти из аккаунта"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(ThemeManager.dangerColor())
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = ThemeManager.pillDrawable(Color.parseColor("#24FF3B5C"), Color.parseColor("#77FF3B5C"), dp(1), dpf(22f))
            setOnClickListener {
                closeSettingsSheet()
                logout()
            }
        })

        scroll.addView(content)
        drawer.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        overlay.addView(drawer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // Smooth slide-in animation from left (like original HTML profile-drawer-panel!)
        val w = resources.displayMetrics.widthPixels.toFloat()
        drawer.translationX = -w
        drawer.animate().translationX(0f).setDuration(220L).start()

        settingsSheet = overlay
        rootFrame.addView(overlay)
    }

    private fun buildWallpaperPreviewTile(
        wp: WallpaperItem,
        active: Boolean,
        isFelix: Boolean,
        accent: Int,
        subtle: Int,
        onSelect: () -> Unit
    ): FrameLayout {
        val tile = FrameLayout(this).apply {
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dpf(14f))
                }
            }
            setOnClickListener { onSelect() }
        }

        if (wp.assetFile != null) {
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                setBackgroundColor(Color.parseColor("#22000000"))
            }
            tile.addView(iv)
            Thread {
                val bmp = ZionMediaStore.getWallpaperThumbnail(this, wp.assetFile)
                if (bmp != null) iv.post { iv.setImageBitmap(bmp) }
            }.apply { isDaemon = true; start() }
        } else if (wp.id == "rain") {
            val bg = FrameLayout(this).apply {
                setBackgroundColor(if (isFelix) Color.parseColor("#2A1036") else Color.parseColor("#04160A"))
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            bg.addView(TextView(this).apply {
                text = if (isFelix) "✿ ❀\n✦ ♡\n❀ ✿" else "0 1 0\n1 0 1\n0 1 1"
                textSize = 14f
                typeface = Typeface.MONOSPACE
                setTextColor(accent)
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            tile.addView(bg)
        } else {
            tile.setBackgroundColor(if (isFelix) Color.parseColor("#180A20") else Color.parseColor("#060D08"))
            tile.addView(TextView(this).apply {
                text = "∅"
                textSize = 24f
                setTextColor(Color.parseColor("#66FFFFFF"))
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }

        val labelTv = TextView(this).apply {
            text = wp.label
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(4), dp(5), dp(4), dp(5))
            setBackgroundColor(Color.parseColor("#AA000000"))
        }
        tile.addView(labelTv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))

        val borderView = View(this).apply {
            background = ThemeManager.pillDrawable(
                Color.TRANSPARENT,
                if (active) accent else subtle,
                if (active) dp(3) else dp(1),
                dpf(14f)
            )
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        tile.addView(borderView)

        if (active) {
            val check = TextView(this).apply {
                text = "✓"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.onAccentText(this@MainActivity))
                gravity = Gravity.CENTER
                background = ThemeManager.circleDrawable(accent)
            }
            tile.addView(check, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(6)
                rightMargin = dp(6)
            })
        }
        return tile
    }

    private fun makeToggleRow(label: String, checked: Boolean, primary: Int, accent: Int, subtle: Int, onToggle: (Boolean) -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = ThemeManager.pillDrawable(Color.parseColor("#22FFFFFF"), subtle, dp(1), dpf(14f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
            addView(TextView(this@MainActivity).apply {
                text = label
                textSize = 14f
                setTextColor(primary)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val pill = TextView(this@MainActivity).apply {
                text = if (checked) "ВКЛ" else "ВЫКЛ"
                textSize = 11f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(if (checked) ThemeManager.onAccentText(this@MainActivity) else primary)
                setPadding(dp(12), dp(5), dp(12), dp(5))
                background = ThemeManager.pillDrawable(if (checked) accent else Color.parseColor("#33FFFFFF"), radiusPx = dpf(12f))
            }
            addView(pill)
            setOnClickListener { onToggle(!checked) }
        }
    }

    private fun sectionLabel(text: String, color: Int): TextView = TextView(this).apply {
        this.text = text
        textSize = 11f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        setTextColor(color)
        setPadding(dp(2), dp(14), 0, dp(7))
    }

    private fun makeChoicePill(label: String, active: Boolean, onClick: () -> Unit): TextView {
        val accent = ThemeManager.accentColor(this)
        val primary = ThemeManager.textPrimary(this)
        val subtle = ThemeManager.subtleStroke(this)
        return TextView(this).apply {
            text = label
            textSize = 13f
            typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.CENTER
            setTextColor(if (active) ThemeManager.onAccentText(this@MainActivity) else primary)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = ThemeManager.pillDrawable(
                if (active) accent else Color.parseColor("#22FFFFFF"),
                if (active) accent else subtle,
                dp(1),
                dpf(14f)
            )
            setOnClickListener { onClick() }
        }
    }

    private fun closeSettingsSheet() {
        settingsSheet?.let { rootFrame.removeView(it) }
        settingsSheet = null
    }

    // ==================== IDENTITY & CHATS NAVIGATION ====================
    private fun loadSavedIdentityOrShowLogin() {
        val sp = getSharedPreferences("zion_native_auth", Context.MODE_PRIVATE)
        myPrivHex = sp.getString("priv", "") ?: ""
        myPubHex = sp.getString("pub", "") ?: ""
        myNick = sp.getString("nick", "@neo") ?: "@neo"
        mySeed = sp.getString("seed", "") ?: ""

        if (myPrivHex.length == 64 && myPubHex.length == 64) {
            loginOverlay.visibility = View.GONE
            startMeshSession()
        } else {
            loginOverlay.visibility = View.VISIBLE
        }
    }

    private fun saveIdentity(priv: String, pub: String, nick: String, seed: String) {
        myPrivHex = priv; myPubHex = pub; myNick = nick; mySeed = seed
        getSharedPreferences("zion_native_auth", Context.MODE_PRIVATE).edit()
            .putString("priv", priv)
            .putString("pub", pub)
            .putString("nick", nick)
            .putString("seed", seed)
            .apply()
    }

    private fun logout() {
        mesh.stop()
        ZionNotifier.stopKeepAlive(this)
        getSharedPreferences("zion_native_auth", Context.MODE_PRIVATE).edit().clear().apply()
        myPrivHex = ""; myPubHex = ""; mySeed = ""
        closeActiveChat()
        loginOverlay.visibility = View.VISIBLE
    }

    private fun startMeshSession() {
        chatsTitle.text = "$myNick ●"
        myAvatarBtn.text = myNick.removePrefix("@").firstOrNull()?.uppercase() ?: "N"
        updateHeaderSubtitle()
        reloadChatList()
        mesh.start(myPrivHex, myPubHex, myNick)
        requestCorePermissionsOnce()
        ZionNotifier.startKeepAlive(this)
    }

    private fun requestCorePermissionsOnce() {
        val sp = getSharedPreferences("zion_native_prefs", Context.MODE_PRIVATE)
        if (sp.getBoolean("asked_core_perms_v21", false)) return
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !ZionNotifier.hasPermission(this)) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (needed.isNotEmpty()) {
            sp.edit().putBoolean("asked_core_perms_v21", true).apply()
            permLauncher.launch(needed.toTypedArray())
        }
    }

    private fun openChat(chat: ChatEntity) {
        stopVoicePlayback()
        clearReply()
        chatSearchQuery = ""
        chatSearchInput.setText("")
        chatSearchBar.visibility = View.GONE

        activePeerPub = chat.pubkey
        mesh.activeChatPubkey = chat.pubkey
        db.clearUnread(chat.pubkey)
        ZionNotifier.cancelForPeer(this, chat.pubkey)

        chatHeaderAvatar.text = chat.name.firstOrNull()?.uppercase() ?: "Z"
        chatHeaderName.text = chat.name
        chatHeaderSub.text = "● P2P прямой · ${chat.nick}"
        chatsScreen.visibility = View.GONE
        activeChatScreen.visibility = View.VISIBLE
        reloadActiveChat(scrollBottom = true)
        reloadChatList()
        rootFrame.post { syncGlassQuads() }
    }

    private fun closeActiveChat() {
        stopVoicePlayback()
        clearReply()
        if (isRecordingVoice) cancelVoiceRecording()
        activePeerPub = null
        mesh.activeChatPubkey = null
        activeChatScreen.visibility = View.GONE
        chatsScreen.visibility = View.VISIBLE
        reloadChatList()
        rootFrame.post { syncGlassQuads() }
    }

    private fun reloadChatList() {
        val list = db.listChats()
        chatListAdapter.submit(list)
        refreshEmptyChatsPanel(list.isEmpty())
        rootFrame.post { syncGlassQuads() }
    }

    private fun refreshEmptyChatsPanel(isEmpty: Boolean = db.listChats().isEmpty()) {
        if (!isEmpty) {
            emptyChatsScroll.visibility = View.GONE
            emptyChatsPanel.visibility = View.GONE
            return
        }
        emptyChatsScroll.visibility = View.VISIBLE
        emptyChatsPanel.visibility = View.VISIBLE
        emptyChatsPanel.removeAllViews()

        val accent = ThemeManager.accentColor(this)
        val primary = ThemeManager.textPrimary(this)
        val soft = ThemeManager.accentSoft(this)
        val onAccent = ThemeManager.onAccentText(this)
        val subtle = ThemeManager.subtleStroke(this)
        val cardBg = ThemeManager.cardFallbackBg(this)

        val infoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = ThemeManager.pillDrawable(cardBg, subtle, dp(1), dpf(18f))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            }
        }
        infoCard.addView(TextView(this).apply {
            text = "Сеть ZION активна — начни чат"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
        })
        infoCard.addView(TextView(this).apply {
            text = "Выбери собеседника из сети ниже, найди по @нику в поиске или обменяйся инвайт-ссылкой."
            textSize = 12.5f
            setTextColor(primary)
            setPadding(0, dp(4), 0, dp(10))
        })

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(TextView(this).apply {
            text = "📋 Мой инвайт"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(onAccent)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = ThemeManager.pillDrawable(accent, radiusPx = dpf(12f))
            setOnClickListener {
                if (myPubHex.length == 64) {
                    copyText(ZionCrypto.buildInviteCode(myNick, myPubHex), "Инвайт скопирован!")
                }
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { rightMargin = dp(8) })

        btnRow.addView(TextView(this).apply {
            text = "🔄 Синхр. историю"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(primary)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = ThemeManager.pillDrawable(Color.parseColor("#33FFFFFF"), subtle, dp(1), dpf(12f))
            setOnClickListener {
                mesh.resync()
                Toast.makeText(this@MainActivity, "Синхронизирую чаты с релеями...", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        infoCard.addView(btnRow)
        emptyChatsPanel.addView(infoCard)

        val peers = mesh.directory.values.filter { it.pubkey != myPubHex }.sortedBy { it.nick.lowercase() }.take(12)
        if (peers.isNotEmpty()) {
            emptyChatsPanel.addView(TextView(this).apply {
                text = "В СЕТИ ZION (${peers.size})"
                textSize = 11f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
                setTextColor(soft)
                setPadding(dp(4), dp(4), 0, dp(6))
            })
            for (entry in peers) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = ThemeManager.pillDrawable(cardBg, subtle, dp(1), dpf(16f))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = dp(7)
                    }
                    setOnClickListener {
                        val existing = db.getChat(entry.pubkey)
                        val chat = existing ?: ChatEntity(
                            entry.pubkey,
                            entry.nick.removePrefix("@"),
                            "${entry.nick}#${entry.tag}",
                            "",
                            System.currentTimeMillis() / 1000L,
                            0
                        ).also { db.upsertChat(it) }
                        openChat(chat)
                    }
                }
                val av = TextView(this).apply {
                    text = entry.nick.removePrefix("@").firstOrNull()?.uppercase() ?: "Z"
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(onAccent)
                    gravity = Gravity.CENTER
                    background = ThemeManager.circleDrawable(accent)
                }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(10), 0, dp(8), 0)
                }
                col.addView(TextView(this).apply {
                    text = entry.nick.removePrefix("@")
                    textSize = 14.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(primary)
                })
                col.addView(TextView(this).apply {
                    text = "${entry.nick}#${entry.tag}"
                    textSize = 11.5f
                    typeface = Typeface.MONOSPACE
                    setTextColor(soft)
                })
                row.addView(av, LinearLayout.LayoutParams(dp(38), dp(38)))
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(TextView(this).apply {
                    text = "Написать →"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(accent)
                })
                emptyChatsPanel.addView(row)
            }
        }
    }

    private fun reloadActiveChat(scrollBottom: Boolean = true) {
        val peer = activePeerPub ?: return
        val allMsgs = db.getMessages(peer)
        val filtered = if (chatSearchQuery.isBlank()) {
            allMsgs
        } else {
            val q = chatSearchQuery.lowercase()
            allMsgs.filter { it.body.lowercase().contains(q) }
        }
        msgAdapter.submit(filtered)
        if (scrollBottom && filtered.isNotEmpty()) {
            msgRecycler.scrollToPosition(filtered.size - 1)
            btnScrollBottom.visibility = View.GONE
        }
        rootFrame.post { syncGlassQuads() }
    }

    private fun updateSearchResults(query: String) {
        searchResultsBox.removeAllViews()
        if (query.isEmpty()) {
            searchResultsBox.visibility = View.GONE
            return
        }
        val accent = ThemeManager.accentColor(this)
        val primary = ThemeManager.textPrimary(this)
        val border = ThemeManager.borderColor(this)

        if (query.startsWith("zion://add/")) {
            val inv = ZionCrypto.parseInviteCode(query)
            if (inv != null) {
                val (invNick, invPub) = inv
                searchResultsBox.visibility = View.VISIBLE
                searchResultsBox.addView(TextView(this).apply {
                    text = "➕ Добавить по инвайту: $invNick#${invPub.take(4).uppercase()}"
                    textSize = 14f
                    setTextColor(accent)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                    background = ThemeManager.pillDrawable(Color.parseColor("#66000000"), border, dp(1), dpf(14f))
                    setOnClickListener {
                        val chat = ChatEntity(invPub, invNick.removePrefix("@"), "$invNick#${invPub.take(4).uppercase()}", "", System.currentTimeMillis() / 1000L, 0)
                        db.upsertChat(chat)
                        searchInput.setText("")
                        openChat(chat)
                    }
                })
                return
            }
        }

        val q = query.lowercase().removePrefix("@")
        val matches = mesh.directory.values.filter {
            it.pubkey != myPubHex && (it.nick.lowercase().contains(q) || it.tag.lowercase().contains(q))
        }.take(6)

        if (matches.isEmpty()) {
            searchResultsBox.visibility = View.GONE
            return
        }
        searchResultsBox.visibility = View.VISIBLE
        for (entry in matches) {
            searchResultsBox.addView(TextView(this).apply {
                text = "💬 ${entry.nick}#${entry.tag}"
                textSize = 14f
                setTextColor(primary)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = ThemeManager.pillDrawable(Color.parseColor("#66000000"), border, dp(1), dpf(14f))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(6)
                }
                setOnClickListener {
                    val existing = db.getChat(entry.pubkey)
                    val chat = existing ?: ChatEntity(
                        entry.pubkey,
                        entry.nick.removePrefix("@"),
                        "${entry.nick}#${entry.tag}",
                        "",
                        System.currentTimeMillis() / 1000L,
                        0
                    ).also { db.upsertChat(it) }
                    searchInput.setText("")
                    openChat(chat)
                }
            })
        }
    }

    private fun copyText(value: String, toastMsg: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("ZION", value))
        Toast.makeText(this, toastMsg, Toast.LENGTH_SHORT).show()
    }

    // ==================== MESH CALLBACKS ====================
    override fun onRelayCountChanged(connected: Int, total: Int) {
        currentRelayCount = connected
        updateHeaderSubtitle()
    }

    override fun onChatsUpdated() { reloadChatList() }

    override fun onMessageAdded(chatPubkey: String, msg: MessageEntity) {
        if (activePeerPub == chatPubkey) reloadActiveChat(scrollBottom = true)
    }

    override fun onMessageDeleted(chatPubkey: String, eventId: String) {
        if (activePeerPub == chatPubkey) reloadActiveChat(scrollBottom = false)
    }

    override fun onMessageUpdated(chatPubkey: String) {
        if (activePeerPub == chatPubkey) reloadActiveChat(scrollBottom = false)
    }

    override fun onDirectoryUpdated(count: Int) {
        val q = searchInput.text.toString().trim()
        if (q.isNotEmpty()) updateSearchResults(q)
        if (db.listChats().isEmpty()) refreshEmptyChatsPanel(true)
    }

    // ==================== OPENGL LIQUID GLASS QUAD SYNC ====================
    private fun syncGlassQuads() {
        if (ThemeManager.getGlassMode(this) == ThemeManager.GLASS_OFF) {
            glView.updateGlassState(GlassFrameState(emptyList(), 0f, 10000f))
            return
        }
        val quads = mutableListOf<GlassQuad>()
        val loc = IntArray(2)
        val rootLoc = IntArray(2)
        rootFrame.getLocationOnScreen(rootLoc)

        fun addViewQuad(v: View, radiusPx: Float, isMe: Boolean, isChrome: Boolean) {
            if (v.visibility != View.VISIBLE || v.width <= 0 || v.height <= 0) return
            v.getLocationOnScreen(loc)
            val l = (loc[0] - rootLoc[0]).toFloat()
            val t = (loc[1] - rootLoc[1]).toFloat()
            quads.add(GlassQuad(l, t, l + v.width, t + v.height, radiusPx, isMe, isChrome))
        }

        if (activeChatScreen.visibility == View.VISIBLE) {
            addViewQuad(chatHeader, 0f, false, true)
            if (composerBar.visibility == View.VISIBLE) {
                addViewQuad(msgInput, dpf(22f), false, true)
            } else if (voiceRecordBar.visibility == View.VISIBLE) {
                addViewQuad(voiceRecordBar, 0f, false, true)
            }

            msgRecycler.getLocationOnScreen(loc)
            val clipTop = (loc[1] - rootLoc[1]).toFloat()
            val clipBottom = clipTop + msgRecycler.height.toFloat()

            for (i in 0 until msgRecycler.childCount) {
                val row = msgRecycler.getChildAt(i)
                val bubble = row.findViewWithTag<View>("glass_bubble") ?: continue
                if (bubble.visibility != View.VISIBLE) continue
                val isMe = (row.getTag(R.id.tag_is_me) as? Boolean) ?: false
                addViewQuad(bubble, dpf(20f), isMe, false)
            }
            glView.updateGlassState(GlassFrameState(quads, clipTop, clipBottom))
        } else if (chatsScreen.visibility == View.VISIBLE) {
            addViewQuad(chatsTopBar, 0f, false, true)
            addViewQuad(searchBarWrap, dpf(24f), false, true)

            chatsRecycler.getLocationOnScreen(loc)
            val clipTop = (loc[1] - rootLoc[1]).toFloat()
            val clipBottom = clipTop + chatsRecycler.height.toFloat()

            for (i in 0 until chatsRecycler.childCount) {
                val card = chatsRecycler.getChildAt(i)
                addViewQuad(card, dpf(24f), false, false)
            }
            glView.updateGlassState(GlassFrameState(quads, clipTop, clipBottom))
        } else {
            glView.updateGlassState(GlassFrameState(emptyList(), 0f, 10000f))
        }
    }

    // ==================== CHAT LIST ADAPTER ====================
    private inner class ChatListAdapter(
        private val onClick: (ChatEntity) -> Unit,
        private val onLongClick: (ChatEntity) -> Unit
    ) : RecyclerView.Adapter<ChatListAdapter.VH>() {
        private var items = listOf<ChatEntity>()
        private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

        fun submit(list: List<ChatEntity>) {
            items = list
            notifyDataSetChanged()
        }

        inner class VH(val root: LinearLayout, val avatar: TextView, val name: TextView, val last: TextView, val time: TextView, val unread: TextView) : RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            }
            val avatar = TextView(parent.context).apply {
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            }
            val col = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
            }
            val name = TextView(parent.context).apply {
                textSize = 15.5f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val last = TextView(parent.context).apply {
                textSize = 13f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            col.addView(name)
            col.addView(last)

            val right = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }
            val time = TextView(parent.context).apply {
                textSize = 11.5f
                typeface = Typeface.MONOSPACE
                maxLines = 1
                isSingleLine = true
            }
            val unread = TextView(parent.context).apply {
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(7), dp(2), dp(7), dp(2))
            }
            right.addView(time)
            right.addView(unread, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })

            row.addView(avatar, LinearLayout.LayoutParams(dp(46), dp(46)))
            row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(right)
            return VH(row, avatar, name, last, time, unread)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val item = items[pos]
            val accent = ThemeManager.accentColor(this@MainActivity)
            val soft = ThemeManager.accentSoft(this@MainActivity)
            val primary = ThemeManager.textPrimary(this@MainActivity)
            val onAccent = ThemeManager.onAccentText(this@MainActivity)
            val glassOff = ThemeManager.getGlassMode(this@MainActivity) == ThemeManager.GLASS_OFF

            val sphereFill = if (ThemeManager.isFelix(this@MainActivity)) Color.parseColor("#CC1B0A24") else Color.parseColor("#CC031408")
            h.avatar.text = item.name.firstOrNull()?.uppercase() ?: "Z"
            h.avatar.setTextColor(accent)
            h.avatar.background = ThemeManager.circleDrawable(sphereFill, accent, dp(2))

            h.name.text = item.name
            h.name.setTextColor(primary)
            h.last.text = item.lastText.ifBlank { item.nick }
            h.last.setTextColor(soft)
            h.time.text = if (item.lastTs > 0) timeFmt.format(Date(item.lastTs * 1000L)) else ""
            h.time.setTextColor(soft)

            if (item.unread > 0) {
                h.unread.visibility = View.VISIBLE
                h.unread.text = item.unread.toString()
                h.unread.setTextColor(onAccent)
                h.unread.background = ThemeManager.pillDrawable(accent, radiusPx = dpf(12f))
            } else {
                h.unread.visibility = View.GONE
            }

            h.root.background = if (glassOff) {
                ThemeManager.pillDrawable(ThemeManager.cardFallbackBg(this@MainActivity), radiusPx = dpf(24f))
            } else null

            h.root.setOnClickListener { onClick(item) }
            h.root.setOnLongClickListener { onLongClick(item); true }
        }
    }

    // ==================== MESSAGE ADAPTER (TEXT+LINKS, VOICE, CIRCLE, PHOTO/VIDEO, REPLY, REACTIONS, DATES!) ====================
    private inner class MessageAdapter(
        private val onVoiceToggle: (MessageEntity) -> Unit,
        private val onVoiceSeek: (MessageEntity, Float) -> Unit,
        private val onMediaClick: (MessageEntity) -> Unit,
        private val onReactionTap: (MessageEntity, String) -> Unit,
        private val onLongClick: (MessageEntity) -> Unit
    ) : RecyclerView.Adapter<MessageAdapter.VH>() {

        private var items = listOf<MessageEntity>()
        private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        private val dayKeyFmt = SimpleDateFormat("yyyyMMdd", Locale.getDefault())
        private val dateLabelFmt = SimpleDateFormat("d MMMM", Locale("ru"))
        private var currentPlayingId: String? = null
        private var currentPlayingProg: Float = 0f

        fun submit(list: List<MessageEntity>) {
            items = list
            notifyDataSetChanged()
        }

        fun setPlayingVoice(id: String?, prog: Float) {
            currentPlayingId = id
            currentPlayingProg = prog
            notifyDataSetChanged()
        }

        fun updateVoiceProgress(id: String, prog: Float) {
            currentPlayingId = id
            currentPlayingProg = prog
            val idx = items.indexOfFirst { it.id == id }
            if (idx >= 0) notifyItemChanged(idx, "progress")
        }

        private fun formatDayPill(tsSec: Long): String {
            val target = Calendar.getInstance().apply { timeInMillis = tsSec * 1000L }
            val today = Calendar.getInstance()
            val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
            return when {
                target.get(Calendar.YEAR) == today.get(Calendar.YEAR) && target.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR) -> "Сегодня"
                target.get(Calendar.YEAR) == yesterday.get(Calendar.YEAR) && target.get(Calendar.DAY_OF_YEAR) == yesterday.get(Calendar.DAY_OF_YEAR) -> "Вчера"
                else -> dateLabelFmt.format(Date(tsSec * 1000L))
            }
        }

        inner class VH(
            val outer: LinearLayout,
            val datePill: TextView,
            val row: LinearLayout,
            val bubbleCol: LinearLayout,
            val bubble: LinearLayout,
            val replyBox: LinearLayout,
            val replyAccent: View,
            val replySenderTv: TextView,
            val replyPreviewTv: TextView,
            val bodyText: TextView,
            val voiceBox: LinearLayout,
            val voicePlayBtn: TextView,
            val voiceWave: WaveformView,
            val voiceDur: TextView,
            val circleVideo: CircleVideoView,
            val mediaCard: FrameLayout,
            val mediaImage: ImageView,
            val mediaPlayOverlay: TextView,
            val metaText: TextView,
            val reactionsRow: LinearLayout
        ) : RecyclerView.ViewHolder(outer)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val outer = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            }

            val datePill = TextView(parent.context).apply {
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#E6FFFFFF"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(4), dp(12), dp(4))
                background = ThemeManager.pillDrawable(Color.parseColor("#66000000"), radiusPx = dpf(14f))
                visibility = View.GONE
            }
            outer.addView(datePill, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(4)
                bottomMargin = dp(10)
            })

            val row = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
            }
            val bubbleCol = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
            }

            val bubble = LinearLayout(parent.context).apply {
                tag = "glass_bubble"
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(9), dp(14), dp(8))
            }

            // Reply quote inside bubble
            val replyBox = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(8), dp(5), dp(10), dp(5))
                background = ThemeManager.pillDrawable(Color.parseColor("#2A000000"), radiusPx = dpf(10f))
                visibility = View.GONE
            }
            val replyAccent = View(parent.context)
            val replyTextCol = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), 0, 0, 0)
            }
            val replySenderTv = TextView(parent.context).apply {
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val replyPreviewTv = TextView(parent.context).apply {
                textSize = 12f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            replyTextCol.addView(replySenderTv)
            replyTextCol.addView(replyPreviewTv)
            replyBox.addView(replyAccent, LinearLayout.LayoutParams(dp(2), ViewGroup.LayoutParams.MATCH_PARENT))
            replyBox.addView(replyTextCol)

            val bodyText = TextView(parent.context).apply {
                textSize = 15.5f
                maxWidth = (resources.displayMetrics.widthPixels * 0.74f).toInt()
                movementMethod = LinkMovementMethod.getInstance()
                highlightColor = Color.TRANSPARENT
            }

            // Voice UI
            val voiceBox = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                visibility = View.GONE
            }
            val voicePlayBtn = TextView(parent.context).apply {
                text = "▶"
                textSize = 15f
                gravity = Gravity.CENTER
            }
            val voiceRight = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
            }
            val voiceWave = WaveformView(parent.context)
            val voiceDur = TextView(parent.context).apply {
                textSize = 11f
                typeface = Typeface.MONOSPACE
            }
            voiceRight.addView(voiceWave, LinearLayout.LayoutParams(dp(156), dp(28)))
            voiceRight.addView(voiceDur, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(2)
            })
            voiceBox.addView(voicePlayBtn, LinearLayout.LayoutParams(dp(40), dp(40)))
            voiceBox.addView(voiceRight)

            // Photo / Video card
            val mediaCard = FrameLayout(parent.context).apply {
                visibility = View.GONE
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, dpf(14f))
                    }
                }
            }
            val mediaImage = ImageView(parent.context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(dp(230), dp(220))
                setBackgroundColor(Color.parseColor("#33000000"))
            }
            val mediaPlayOverlay = TextView(parent.context).apply {
                text = "▶"
                textSize = 24f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = ThemeManager.circleDrawable(Color.parseColor("#99000000"))
                layoutParams = FrameLayout.LayoutParams(dp(54), dp(54), Gravity.CENTER)
                visibility = View.GONE
            }
            mediaCard.addView(mediaImage)
            mediaCard.addView(mediaPlayOverlay)

            val metaText = TextView(parent.context).apply {
                textSize = 10.5f
                typeface = Typeface.MONOSPACE
                gravity = Gravity.END
            }

            bubble.addView(replyBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(5)
            })
            bubble.addView(bodyText)
            bubble.addView(voiceBox)
            bubble.addView(mediaCard)
            bubble.addView(metaText, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.END
                topMargin = dp(4)
            })

            val circleVideo = CircleVideoView(parent.context).apply { visibility = View.GONE }

            val reactionsRow = LinearLayout(parent.context).apply {
                orientation = LinearLayout.HORIZONTAL
                visibility = View.GONE
                setPadding(dp(4), dp(4), dp(4), 0)
            }

            bubbleCol.addView(bubble)
            bubbleCol.addView(circleVideo)
            bubbleCol.addView(reactionsRow)
            row.addView(bubbleCol)
            outer.addView(row)
            return VH(
                outer, datePill, row, bubbleCol, bubble, replyBox, replyAccent, replySenderTv, replyPreviewTv,
                bodyText, voiceBox, voicePlayBtn, voiceWave, voiceDur, circleVideo, mediaCard, mediaImage, mediaPlayOverlay, metaText, reactionsRow
            )
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(h: VH, pos: Int, payloads: MutableList<Any>) {
            if (payloads.contains("progress")) {
                val m = items[pos]
                val prog = if (currentPlayingId == m.id) currentPlayingProg else 0f
                h.voiceWave.setProgress(prog)
                return
            }
            super.onBindViewHolder(h, pos, payloads)
        }

        override fun onBindViewHolder(h: VH, pos: Int) {
            val m = items[pos]
            val accent = ThemeManager.accentColor(this@MainActivity)
            val soft = ThemeManager.accentSoft(this@MainActivity)
            val primary = ThemeManager.textPrimary(this@MainActivity)
            val onAccent = ThemeManager.onAccentText(this@MainActivity)
            val glassOff = ThemeManager.getGlassMode(this@MainActivity) == ThemeManager.GLASS_OFF
            val showBorders = ThemeManager.showBubbleBorders(this@MainActivity)

            // Date separator pill
            val curDay = dayKeyFmt.format(Date(m.createdAt * 1000L))
            val prevDay = if (pos > 0) dayKeyFmt.format(Date(items[pos - 1].createdAt * 1000L)) else ""
            if (pos == 0 || curDay != prevDay) {
                h.datePill.visibility = View.VISIBLE
                h.datePill.text = formatDayPill(m.createdAt)
            } else {
                h.datePill.visibility = View.GONE
            }

            h.row.gravity = if (m.fromMe) Gravity.END else Gravity.START
            h.bubbleCol.gravity = if (m.fromMe) Gravity.END else Gravity.START
            h.outer.setTag(R.id.tag_is_me, m.fromMe)

            // Reactions strip below bubble/circle
            h.reactionsRow.removeAllViews()
            if (m.reactions.isNotEmpty()) {
                h.reactionsRow.visibility = View.VISIBLE
                for (em in m.reactions) {
                    val chip = TextView(this@MainActivity).apply {
                        text = em
                        textSize = 13f
                        setPadding(dp(8), dp(2), dp(8), dp(2))
                        background = ThemeManager.pillDrawable(Color.parseColor("#88000000"), ThemeManager.subtleStroke(this@MainActivity), dp(1), dpf(12f))
                        setOnClickListener { onReactionTap(m, em) }
                    }
                    h.reactionsRow.addView(chip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = dp(4)
                    })
                }
            } else {
                h.reactionsRow.visibility = View.GONE
            }

            // Video Circle renders as pure Telegram circle!
            if (m.type == "circle" && !m.mediaPath.isNullOrBlank()) {
                h.bubble.visibility = View.GONE
                h.circleVideo.visibility = View.VISIBLE
                h.circleVideo.bind(m.mediaPath, m.duration, accent)
                h.circleVideo.setOnLongClickListener { onLongClick(m); true }
                return
            }

            h.circleVideo.visibility = View.GONE
            h.bubble.visibility = View.VISIBLE

            h.bubble.background = if (glassOff) {
                ThemeManager.pillDrawable(
                    if (m.fromMe) ThemeManager.bubbleFallbackMe(this@MainActivity) else ThemeManager.bubbleFallbackPeer(this@MainActivity),
                    if (showBorders) ThemeManager.borderColor(this@MainActivity) else Color.TRANSPARENT,
                    if (showBorders) dp(1) else 0,
                    dpf(20f)
                )
            } else null

            // Reply quote block
            if (!m.replyPreview.isNullOrBlank()) {
                h.replyBox.visibility = View.VISIBLE
                h.replyAccent.setBackgroundColor(accent)
                h.replySenderTv.text = m.replySender ?: "Ответ"
                h.replySenderTv.setTextColor(accent)
                h.replyPreviewTv.text = m.replyPreview
                h.replyPreviewTv.setTextColor(soft)
            } else {
                h.replyBox.visibility = View.GONE
            }

            val timeStr = timeFmt.format(Date(m.createdAt * 1000L))
            h.metaText.text = "$timeStr · E2EE"
            h.metaText.setTextColor(soft)

            when (m.type) {
                "voice" -> {
                    h.bodyText.visibility = View.GONE
                    h.mediaCard.visibility = View.GONE
                    h.voiceBox.visibility = View.VISIBLE

                    val isThisPlaying = (currentPlayingId == m.id)
                    h.voicePlayBtn.text = if (isThisPlaying) "❚❚" else "▶"
                    h.voicePlayBtn.setTextColor(onAccent)
                    h.voicePlayBtn.background = ThemeManager.circleDrawable(accent)
                    h.voicePlayBtn.setOnClickListener { onVoiceToggle(m) }

                    val prog = if (isThisPlaying) currentPlayingProg else 0f
                    val wf = if (m.waveform.isNotEmpty()) m.waveform else listOf(35, 65, 50, 85, 60, 78, 45, 70, 58, 42, 68, 52)
                    h.voiceWave.configure(wf, accent, Color.parseColor("#55FFFFFF"), prog)
                    h.voiceWave.onSeek = { p -> onVoiceSeek(m, p) }

                    val hasAudio = !m.mediaPath.isNullOrBlank() && File(m.mediaPath).exists()
                    h.voiceDur.text = if (hasAudio) String.format("0:%02d", m.duration.coerceAtLeast(1)) else "0:${String.format("%02d", m.duration)} · нет аудио"
                    h.voiceDur.setTextColor(soft)
                }
                "media" -> {
                    h.bodyText.visibility = View.GONE
                    h.voiceBox.visibility = View.GONE
                    h.mediaCard.visibility = View.VISIBLE
                    h.mediaPlayOverlay.visibility = if (m.mediaKind == "video") View.VISIBLE else View.GONE
                    h.mediaImage.setImageBitmap(null)
                    val path = m.mediaPath
                    if (!path.isNullOrBlank()) {
                        Thread {
                            val bmp = if (m.mediaKind == "video") {
                                ZionMediaStore.getVideoThumbnail(path)
                            } else {
                                ZionMediaStore.getImageBitmap(path, 720)
                            }
                            if (bmp != null) h.mediaImage.post { h.mediaImage.setImageBitmap(bmp) }
                        }.apply { isDaemon = true; start() }
                    }
                    h.mediaCard.setOnClickListener { onMediaClick(m) }
                    h.mediaCard.setOnLongClickListener { onLongClick(m); true }
                }
                else -> {
                    h.voiceBox.visibility = View.GONE
                    h.mediaCard.visibility = View.GONE
                    h.bodyText.visibility = View.VISIBLE
                    h.bodyText.text = buildLinkifiedText(m.body, accent)
                    h.bodyText.setTextColor(primary)
                    h.bodyText.setOnLongClickListener { onLongClick(m); true }
                }
            }

            h.bubble.setOnLongClickListener { onLongClick(m); true }
        }
    }
}
