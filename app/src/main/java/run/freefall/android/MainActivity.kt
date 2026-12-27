package run.freefall.android

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.provider.DocumentsContract
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ArrayAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import rikka.shizuku.Shizuku
import run.freefall.android.core.Mode
import run.freefall.android.data.PrimusStore
import run.freefall.android.files.AndroidFileManager
import run.freefall.android.files.AndroidDocumentProcessor
import run.freefall.android.files.FileOperationJournal
import run.freefall.android.foundation.domain.AssistantMessage
import run.freefall.android.foundation.domain.Conversation
import run.freefall.android.foundation.domain.MessageRole
import java.util.UUID

/**
 * Primus Android uses five tabs: Chat, Files, Settings, Safety and Activity.
 * The agent itself runs in [FreefallService] as a foreground service.
 */
class MainActivity : Activity(), AgentBus.Listener {
    companion object {
        @Volatile var foreground = false
            private set
        private const val REQ_CAPTURE = 1001
        private const val REQ_MIC = 1002
        private const val REQ_NOTIF = 1003
        private const val REQ_SMS = 1004
        private const val REQ_EXPORT_LOG = 1005
        private const val REQ_PICK_FOLDER = 1006
        private const val REQ_SHIZUKU = 3001
        @Volatile private var recoveryPerformed = false

        private val BG = Color.parseColor("#FAF9F6")
        private val CARD = Color.parseColor("#FFFFFF")
        private val CARD_STROKE = Color.parseColor("#E4E1D8")
        private val FIELD = Color.parseColor("#FFFFFF")
        private val BORDER = Color.parseColor("#D8D4CA")
        private val TEXT = Color.parseColor("#24221F")
        private val MUTED = Color.parseColor("#77736A")
        private val ACCENT = Color.parseColor("#C4633F")
        private val ACCENT_SOFT = Color.parseColor("#F4E4DC")
        private val OK_GREEN = Color.parseColor("#27865B")
        private val WARN = Color.parseColor("#B56B2A")

        private val TAB_TITLES = listOf("Chat", "Files", "Settings", "Safety", "Activity")
        private val TAB_SUBS = listOf(
            "Your assistant",
            "Browse and manage approved files",
            "Configure Primus",
            "Control what Primus can do",
            "What Primus has been doing",
        )
    }

    private lateinit var prefs: Prefs
    private lateinit var store: PrimusStore
    private lateinit var chatTranscript: TextView
    private lateinit var taskHistoryText: TextView
    private lateinit var fileAccessStatus: TextView
    private lateinit var fileHistoryText: TextView
    private var currentConversationId: String = ""
    private lateinit var urlInput: EditText
    private lateinit var modeGroup: RadioGroup
    private lateinit var modeDesc: TextView
    private lateinit var consentCheck: CheckBox
    private lateinit var speakCheck: CheckBox
    private lateinit var statusText: TextView
    private lateinit var infoText: TextView
    private lateinit var logText: TextView
    private lateinit var startBtn: TextView
    private lateinit var stopBtn: TextView
    private lateinit var setupHint: TextView
    private lateinit var pttBtn: TextView
    private lateinit var continuousBtn: TextView
    private lateinit var wakeBtn: TextView
    private lateinit var input: EditText
    private lateinit var sendBtn: TextView
    private lateinit var embeddedCheck: CheckBox
    private lateinit var providerInput: EditText
    private lateinit var deciderInput: EditText
    private lateinit var sttInput: EditText
    private lateinit var openrouterInput: EditText
    private lateinit var openaiInput: EditText
    private lateinit var deepseekInput: EditText
    private lateinit var geminiInput: EditText
    private lateinit var mimoInput: EditText
    private lateinit var extraEnvInput: EditText
    private lateinit var maxTurnsInput: EditText
    private var approvalStatusView: TextView? = null
    private lateinit var headerSub: TextView
    private lateinit var headerStatus: TextView
    private lateinit var screens: List<View>
    private lateinit var navItems: List<TextView>
    private var selectedTab = 0
    private val permStatus = HashMap<String, TextView>()
    private val logBuffer = StringBuilder()
    private val shizukuListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == REQ_SHIZUKU) {
            val ok = grantResult == PackageManager.PERMISSION_GRANTED
            AgentBus.log(if (ok) "Shizuku permission granted" else "Shizuku permission denied")
            if (ok) PrivilegedShell.init(applicationContext)
            runOnUiThread { updatePerms() }
        }
    }

    private val dp get() = resources.displayMetrics.density

    private fun d(v: Int): Int = (v * dp).toInt()

    private fun rounded(color: Int, radiusDp: Float, strokeColor: Int? = null, strokeDp: Float = 1f): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radiusDp * dp
            if (strokeColor != null) setStroke((strokeDp * dp).toInt().coerceAtLeast(1), strokeColor)
        }

    private fun textView(text: String, sizeSp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun action(text: String, bg: Int, fg: Int, stroke: Int? = null): TextView =
        TextView(this).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(fg)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = rounded(bg, 12f, stroke)
            setPadding(d(14), d(10), d(14), d(10))
            isClickable = true
            isFocusable = true
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        store = PrimusStore(this)
        if (!recoveryPerformed) {
            store.markInterruptedTasksForReview()
            recoveryPerformed = true
        }
        val savedConversation = store.getConversation(prefs.activeConversationId) ?: store.ensureConversation()
        currentConversationId = savedConversation.id
        prefs.activeConversationId = currentConversationId
        AgentBus.init(this)
        PrivilegedShell.init(applicationContext)
        window.statusBarColor = BG
        if (Build.VERSION.SDK_INT >= 26) window.navigationBarColor = BG
        window.navigationBarColor = BG
        setContentView(buildUi())
        renderConversation()
        renderTaskHistory()
        showTab(savedInstanceState?.getInt("tab", 0) ?: 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", selectedTab)
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        AgentBus.addListener(this)
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuListener) }
        updatePerms()
        refreshFileHistory()
    }

    override fun onPause() {
        foreground = false
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuListener) }
        AgentBus.removeListener(this)
        prefs.brainUrl = urlInput.text.toString()
        saveBrainSettings()
        super.onPause()
    }

    private fun saveBrainSettings() {
        prefs.embeddedBrain = embeddedCheck.isChecked
        prefs.provider = providerInput.text.toString()
        prefs.decider = deciderInput.text.toString()
        prefs.stt = sttInput.text.toString()
        prefs.openrouterKey = openrouterInput.text.toString()
        prefs.openaiKey = openaiInput.text.toString()
        prefs.deepseekKey = deepseekInput.text.toString()
        prefs.geminiKey = geminiInput.text.toString()
        prefs.mimoKey = mimoInput.text.toString()
        prefs.extraEnv = extraEnvInput.text.toString()
        prefs.maxTurns = (maxTurnsInput.text.toString().trim().toIntOrNull() ?: 0).coerceIn(0, 9999)
    }

    // ------------------------------------------------------------ UI shell

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }

        // Header with a live status pill visible on every tab.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(18), d(16), d(18), d(12))
        }
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(textView("Primus", 24f, TEXT, bold = true))
        headerSub = textView(TAB_SUBS[0], 12f, MUTED)
        titles.addView(headerSub)
        header.addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerStatus = textView("Offline", 12f, MUTED, bold = true).apply {
            background = rounded(Color.parseColor("#F1EFE9"), 20f, BORDER)
            setPadding(d(12), d(6), d(12), d(6))
        }
        header.addView(headerStatus)
        root.addView(header)

        val content = FrameLayout(this)
        screens = listOf(screenRun(), screenFiles(), screenSettings(), screenSafety(), screenLog())
        for (s in screens) {
            content.addView(
                s,
                FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT),
            )
        }
        root.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(
            View(this).apply { setBackgroundColor(CARD_STROKE) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(1)),
        )
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.parseColor("#F1EFE9"))
            setPadding(d(8), d(8), d(8), d(8))
        }
        navItems = TAB_TITLES.mapIndexed { i, title ->
            val item = textView(title, 13f, MUTED, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, d(10), 0, d(10))
                isClickable = true
                setOnClickListener { showTab(i) }
            }
            nav.addView(
                item,
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = d(4)
                    marginEnd = d(4)
                },
            )
            item
        }
        root.addView(nav)
        return root
    }

    private fun showTab(index: Int) {
        val i = index.coerceIn(0, screens.size - 1)
        selectedTab = i
        screens.forEachIndexed { n, v -> v.visibility = if (n == i) View.VISIBLE else View.GONE }
        navItems.forEachIndexed { n, item ->
            val selected = n == i
            item.setTextColor(if (selected) TEXT else MUTED)
            item.background = if (selected) rounded(ACCENT_SOFT, 12f) else null
        }
        headerSub.text = TAB_SUBS[i]
        if (i == 1) refreshFileHistory()
    }

    private fun screen(build: LinearLayout.() -> Unit): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(10), d(16), d(28))
            build()
        }
        scroll.addView(
            column,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT),
        )
        return scroll
    }

    // ------------------------------------------------------------ Chat tab

    private fun screenRun(): View = screen {
        // A calm, conversation-first home. Setup and service controls stay secondary.
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(4), d(18), d(4), d(16))
            addView(textView("Good to see you.", 26f, TEXT, bold = true))
            addView(textView(
                "What would you like help with today?",
                15f, MUTED,
            ).apply { setPadding(0, d(5), 0, 0) })
        })

        addView(card {
            val heading = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(textView("Conversation", 13f, TEXT, bold = true),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(action("New chat", ACCENT_SOFT, ACCENT, BORDER).apply {
                    setOnClickListener { createNewConversation() }
                })
                addView(action("History", Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
                    setOnClickListener { showConversationHistory() }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginStart = d(6)
                })
            }
            addView(heading)
            chatTranscript = textView("Your messages will appear here.", 14f, TEXT).apply {
                setPadding(d(2), d(12), d(2), d(4))
                setLineSpacing(d(3).toFloat(), 1.05f)
            }
            addView(chatTranscript)
        })
        addView(card {
            addView(textView("Start with a message", 13f, MUTED, bold = true))
            input = EditText(this@MainActivity).apply {
                hint = "Message Primus…"
                setHintTextColor(MUTED)
                setTextColor(TEXT)
                textSize = 16f
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                minLines = 4
                maxLines = 7
                gravity = Gravity.TOP or Gravity.START
                background = rounded(Color.parseColor("#FAF9F6"), 14f, BORDER)
                setPadding(d(14), d(14), d(14), d(14))
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                setOnEditorActionListener { _, actionId, _ ->
                    if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND) {
                        sendTyped()
                        true
                    } else false
                }
            }
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = d(10)
            })
            val actions = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, d(10), 0, 0)
            }
            pttBtn = action("Hold to talk", ACCENT_SOFT, ACCENT, BORDER).apply {
                setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            v.alpha = 0.7f
                            val svc = FreefallService.instance
                            if (svc != null && AgentBus.state.running) svc.startTalk() else toast("Start Primus first")
                            true
                        }
                        MotionEvent.ACTION_UP -> {
                            v.alpha = 1f
                            v.performClick()
                            FreefallService.instance?.takeIf { AgentBus.state.running }?.stopTalk()
                            true
                        }
                        MotionEvent.ACTION_CANCEL -> {
                            v.alpha = 1f
                            FreefallService.instance?.takeIf { AgentBus.state.running }?.stopTalk()
                            true
                        }
                        else -> false
                    }
                }
                setOnClickListener {}
            }
            actions.addView(pttBtn, LinearLayout.LayoutParams(0, d(48), 1f))
            sendBtn = action("Send  ↑", ACCENT, Color.WHITE).apply {
                setOnClickListener { sendTyped() }
            }
            actions.addView(sendBtn, LinearLayout.LayoutParams(0, d(48), 1f).apply {
                marginStart = d(8)
            })
            addView(actions)
            addView(textView(
                "Hold the voice button to speak. Send a message with the arrow.",
                11f, MUTED,
            ).apply { setPadding(0, d(9), 0, 0) })
        })

        addView(textView("A few ways to get started", 14f, TEXT, bold = true).apply {
            setPadding(d(4), d(12), d(4), d(8))
        })
        addView(card {
            val suggestions = listOf(
                "Help me organise my day" to "Help me organise my day.",
                "Explain something to me" to "Explain this topic to me in simple terms: ",
                "Understand what's on my screen" to "Look at my current screen and explain what is happening.",
            )
            suggestions.forEachIndexed { index, pair ->
                val item = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(d(4), d(12), d(4), d(12))
                    isClickable = true
                    isFocusable = true
                    background = rounded(Color.TRANSPARENT, 10f)
                    addView(textView(pair.first, 14f, TEXT), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(textView("›", 22f, MUTED))
                    setOnClickListener {
                        input.setText(pair.second)
                        input.setSelection(input.text.length)
                        input.requestFocus()
                    }
                }
                addView(item)
                if (index != suggestions.lastIndex) addView(View(this@MainActivity).apply {
                    setBackgroundColor(CARD_STROKE)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(1)))
            }
        })

        addView(card {
            val top = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(textView("Primus status", 13f, TEXT, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            statusText = textView("Offline", 12f, MUTED, bold = true)
            top.addView(statusText)
            addView(top)
            infoText = textView("Start Primus when you're ready. Your safety settings stay in effect.", 12f, MUTED).apply {
                setPadding(0, d(5), 0, d(10))
            }
            addView(infoText)
            val controls = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            startBtn = action("Start Primus", ACCENT, Color.WHITE).apply {
                setOnClickListener {
                    val st = AgentBus.state
                    val svc = FreefallService.instance
                    when {
                        !st.running -> startFlow()
                        st.paused -> svc?.resumeAgent()
                        else -> svc?.pauseAgent()
                    }
                }
            }
            stopBtn = action("Stop", Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
                setOnClickListener {
                    if (AgentBus.state.running) {
                        startService(Intent(this@MainActivity, FreefallService::class.java).setAction(FreefallService.ACTION_STOP))
                        AgentBus.log("Stopping Primus…")
                    } else {
                        stopService(Intent(this@MainActivity, FreefallService::class.java))
                    }
                }
            }
            controls.addView(startBtn, LinearLayout.LayoutParams(0, d(46), 1f))
            controls.addView(stopBtn, LinearLayout.LayoutParams(0, d(46), 1f).apply { marginStart = d(8) })
            addView(controls)
            val voiceOptions = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, d(10), 0, 0)
            }
            continuousBtn = action("Continuous · Off", Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
                setOnClickListener {
                    val svc = FreefallService.instance
                    if (svc == null || !AgentBus.state.running) {
                        toast("Start Primus first")
                        return@setOnClickListener
                    }
                    if (AgentBus.state.continuous) svc.stopContinuous() else svc.startContinuous()
                }
            }
            wakeBtn = action("Wake word · Off", Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
                setOnClickListener {
                    val svc = FreefallService.instance
                    if (svc == null || !AgentBus.state.running) {
                        toast("Start Primus first")
                        return@setOnClickListener
                    }
                    if (AgentBus.state.wake) svc.stopWakeWord() else svc.startWakeWord()
                }
            }
            voiceOptions.addView(continuousBtn, LinearLayout.LayoutParams(0, d(42), 1f))
            voiceOptions.addView(wakeBtn, LinearLayout.LayoutParams(0, d(42), 1f).apply { marginStart = d(8) })
            addView(voiceOptions)
            addView(textView(
                "Push to talk: hold while speaking. Continuous: speak naturally and pause to send. Wake word: say “Hey Primus”.",
                11f, MUTED,
            ).apply { setPadding(0, d(8), 0, 0) })
        })
    }

    // ------------------------------------------------------------ Files tab

    private fun screenFiles(): View = screen {
        addView(LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(4), d(18), d(4), d(14))
            addView(textView("Your files.", 26f, TEXT, bold = true))
            addView(textView(
                "Give Primus access to a folder you choose. It can manage items only inside that folder.",
                14f, MUTED,
            ).apply { setPadding(0, d(5), 0, 0) })
        })
        addView(card {
            addView(textView("File workspace", 13f, TEXT, bold = true))
            fileAccessStatus = textView(
                if (prefs.fileTreeUri.isBlank()) "No folder has been approved yet." else "A folder grant is saved on this device. You can change or revoke it at any time.",
                12f, MUTED,
            ).apply { setPadding(0, d(5), 0, d(10)) }
            addView(fileAccessStatus)
            addView(action("Open file workspace", ACCENT, Color.WHITE).apply {
                setOnClickListener { showFileManager() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(48)))
            addView(action("Choose a different folder", Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
                setOnClickListener { pickFileFolder() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(44)).apply { topMargin = d(8) })
            addView(action("Revoke folder access", Color.parseColor("#FCEDEA"), Color.parseColor("#A33E32"), Color.parseColor("#E8C9C3")).apply {
                setOnClickListener {
                    val saved = prefs.fileTreeUri
                    if (saved.isBlank()) {
                        toast("No folder access is saved")
                    } else {
                        FreefallService.instance?.cancelPendingFileRequests()
                        val savedUri = Uri.parse(saved)
                        val savedGrant = contentResolver.persistedUriPermissions.firstOrNull { it.uri == savedUri }
                        val flags = (if (savedGrant?.isReadPermission == true) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                            (if (savedGrant?.isWritePermission == true) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                        if (flags != 0) runCatching { contentResolver.releasePersistableUriPermission(savedUri, flags) }
                        prefs.fileTreeUri = ""
                        if (::fileAccessStatus.isInitialized) fileAccessStatus.text = "No folder has been approved yet."
                        toast("Folder access revoked")
                    }
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(44)).apply { topMargin = d(8) })
        })
        addView(card {
            addView(textView("Available now", 13f, TEXT, bold = true))
            addView(textView(
                "Browse folders · Search names · Preview text files · Open files in another app · Create text files/folders · Rename · Move · Copy · Delete after confirmation. Chat can use the same approved folder through scoped file tools.",
                12f, MUTED,
            ).apply { setPadding(0, d(6), 0, 0) })
        })
        addView(card {
            addView(textView("Recent file activity", 13f, TEXT, bold = true))
            fileHistoryText = textView(
                FileOperationJournal.history(this@MainActivity, prefs.fileTreeUri).ifEmpty { listOf("No file operations recorded yet.") }.joinToString("\n"),
                12f, MUTED,
            ).apply { setPadding(0, d(6), 0, d(8)) }
            addView(fileHistoryText)
            addView(action("Undo last reversible change", Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
                setOnClickListener { showFileUndo() }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(44)))
        })
        addView(card {
            addView(textView("Privacy and deletion", 13f, TEXT, bold = true))
            addView(textView(
                "Primus does not scan all storage. Access is limited to the folder you select. Deletion may be permanent because Android storage providers do not share a universal recycle-bin API; Primus warns before deleting and cannot guarantee recovery.",
                12f, MUTED,
            ).apply { setPadding(0, d(6), 0, 0) })
        })
    }

    // ------------------------------------------------------------ Settings tab

    private fun screenSettings(): View = screen {
        addView(card {
            addView(textView("Brain endpoint", 12f, MUTED, bold = true))
            addView(textView("With the embedded brain enabled, keep the default local endpoint. For a computer-hosted brain, enter its WebSocket address or use adb reverse.", 11f, MUTED).apply {
                setPadding(0, d(2), 0, d(8))
            })
            urlInput = EditText(this@MainActivity).apply {
                setText(prefs.brainUrl)
                setTextColor(TEXT)
                setHintTextColor(MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                isSingleLine = true
                background = rounded(FIELD, 10f, BORDER)
                setPadding(d(12), d(10), d(12), d(10))
            }
            addView(urlInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(textView("Changes to the endpoint or mode take effect after restarting the service.", 11f, MUTED).apply {
                setPadding(0, d(6), 0, 0)
            })
        })

        addView(card {
            addView(textView("Embedded brain", 12f, MUTED, bold = true))
            addView(textView("Runs the Freefall brain on this phone. A model API key and internet access are required.", 11f, MUTED).apply {
                setPadding(0, d(2), 0, d(6))
            })
            embeddedCheck = CheckBox(this@MainActivity).apply {
                text = "Run the brain on this phone"
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isChecked = prefs.embeddedBrain
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            }
            addView(embeddedCheck)
            addView(fieldLabel("Planner（provider）"))
            providerInput = field(prefs.provider, "mimo:mimo-v2.6-flash")
            addView(providerInput)
            addView(fieldLabel("Safety decision model"))
            deciderInput = field(prefs.decider, "openai:gpt-6-luna")
            addView(deciderInput)
            addView(fieldLabel("Speech-to-text provider"))
            sttInput = field(prefs.stt, "openai:gpt-4o-mini-transcribe · enter off to disable")
            addView(sttInput)
            addView(fieldLabel("OPENROUTER_API_KEY"))
            openrouterInput = field(prefs.openrouterKey, "sk-or-…", secret = true)
            addView(openrouterInput)
            addView(fieldLabel("OPENAI_API_KEY"))
            openaiInput = field(prefs.openaiKey, "sk-…", secret = true)
            addView(openaiInput)
            addView(fieldLabel("GEMINI_API_KEY"))
            geminiInput = field(prefs.geminiKey, "AIza…（Google AI Studio API key）", secret = true)
            addView(geminiInput)
            addView(fieldLabel("DEEPSEEK_API_KEY"))
            deepseekInput = field(prefs.deepseekKey, "API key · provider: deepseek:deepseek-flash", secret = true)
            addView(deepseekInput)
            addView(fieldLabel("MIMO_API_KEY"))
            mimoInput = field(prefs.mimoKey, "API key · provider: mimo:mimo-v2.6-flash", secret = true)
            addView(mimoInput)
            addView(textView("Recommended: Gemini uses gemini:gemini-2.5-flash with the local safety decider. MiMo and DeepSeek are also supported.", 11f, MUTED).apply {
                setPadding(0, d(6), 0, 0)
            })
            addView(fieldLabel("Additional environment variables · one KEY=VALUE per line"))
            addView(textView("Optional provider keys and FREEFALL_* overrides.", 11f, MUTED))
            extraEnvInput = field(prefs.extraEnv, "ANTHROPIC_API_KEY=…", secret = false, multiLine = true)
            addView(extraEnvInput)
            addView(fieldLabel("Maximum planning rounds · 0 uses defaults"))
            maxTurnsInput = field(prefs.maxTurns.toString(), "0", secret = false).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                isSingleLine = true
            }
            addView(maxTurnsInput)
            addView(textView("API keys are encrypted with Android Keystore AES-GCM. Planning-round changes require a service restart. These settings apply to the embedded brain.", 11f, MUTED).apply {
                setPadding(0, d(6), 0, 0)
            })
        })
    }

    private val approvalTick = object : Runnable {
        override fun run() {
            renderTemporaryApproval()
            approvalStatusView?.postDelayed(this, 1000L)
        }
    }

    private fun renderTemporaryApproval() {
        val view = approvalStatusView ?: return
        val remaining = TemporaryApproval.remainingMs()
        view.text = if (remaining > 0L) {
            val seconds = (remaining + 999L) / 1000L
            val minutes = seconds / 60L
            val rest = seconds % 60L
            "Global approval active · %02d:%02d remaining".format(java.util.Locale.US, minutes, rest)
        } else {
            "Global approval inactive · individual confirmation required"
        }
        view.removeCallbacks(approvalTick)
        if (remaining > 0L) view.postDelayed(approvalTick, 1000L)
    }

    // ------------------------------------------------------------ Safety tab

    private fun screenSafety(): View = screen {
        addView(card {
            addView(textView("Safety mode", 12f, MUTED, bold = true))
            modeGroup = RadioGroup(this@MainActivity).apply { orientation = RadioGroup.VERTICAL }
            val items = listOf(
                Mode.DRY_RUN to "Preview · plans actions but does not execute them",
                Mode.BACKGROUND to "Background · operates through accessibility",
                Mode.DRIVE to "Drive · allows direct taps and swipes",
                Mode.GUIDE to "Guide · explains and annotates without acting",
            )
            for ((mode, label) in items) {
                val rb = RadioButton(this@MainActivity).apply {
                    id = View.generateViewId()
                    text = label
                    tag = mode
                    setTextColor(TEXT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                }
                modeGroup.addView(rb)
                if (mode == prefs.mode) modeGroup.check(rb.id)
            }
            addView(modeGroup)
            modeDesc = textView("", 12f, MUTED).apply { setPadding(d(4), d(4), 0, 0) }
            addView(modeDesc)
            modeGroup.setOnCheckedChangeListener { group, checkedId ->
                val mode = group.findViewById<RadioButton>(checkedId)?.tag as? Mode ?: return@setOnCheckedChangeListener
                prefs.mode = mode
                renderModeDesc(mode)
            }
            renderModeDesc(prefs.mode)

            consentCheck = CheckBox(this@MainActivity).apply {
                text = "I consent to direct screen control in Drive mode. I can revoke this at any time."
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isChecked = prefs.driveConsent
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                setPadding(0, d(8), 0, 0)
                setOnCheckedChangeListener { _, checked ->
                    prefs.driveConsent = checked
                    FreefallService.instance?.updateDriveConsent(checked)
                }
            }
            addView(consentCheck)

            addView(textView("Temporary global approval", 13f, TEXT, bold = true).apply {
                setPadding(0, d(12), 0, d(4))
            })
            addView(textView(
                "Approve all assistant action requests for a limited period. This replaces repeated confirmation prompts while active; Android permissions and protected safety restrictions still apply. Approval is cleared when Primus stops or the app process restarts.",
                12f, MUTED,
            ).apply { setPadding(0, 0, 0, d(8)) })
            approvalStatusView = textView("", 13f, TEXT, bold = true).apply {
                setPadding(0, d(4), 0, d(8))
            }
            addView(approvalStatusView)
            val approvalDurations = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (minutes in listOf(5, 10, 15, 30, 60)) {
                approvalDurations.addView(action("${minutes}m", ACCENT_SOFT, ACCENT, BORDER).apply {
                    setOnClickListener {
                        TemporaryApproval.grant(minutes)
                        renderTemporaryApproval()
                        AgentBus.log("Global action approval granted for ${minutes} minutes")
                    }
                }, LinearLayout.LayoutParams(0, d(42), 1f).apply {
                    marginEnd = d(4)
                })
            }
            addView(approvalDurations)
            addView(action("Revoke approval now", Color.parseColor("#FCE8E5"), WARN, BORDER).apply {
                setOnClickListener {
                    TemporaryApproval.revoke()
                    renderTemporaryApproval()
                    AgentBus.log("Global action approval revoked")
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(42)).apply {
                topMargin = d(8)
            })
            renderTemporaryApproval()

            speakCheck = CheckBox(this@MainActivity).apply {
                text = "Speak replies, action results and errors using Android text-to-speech"
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isChecked = prefs.speakReplies
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                setOnCheckedChangeListener { _, checked ->
                    prefs.speakReplies = checked
                    FreefallService.instance?.updateSpeakReplies(checked)
                }
            }
            addView(speakCheck)

            val chipCheck = CheckBox(this@MainActivity).apply {
                text = "Show the floating control pill with status, talk and stop controls."
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isChecked = prefs.showOverlayChip
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                setOnCheckedChangeListener { _, checked ->
                    prefs.showOverlayChip = checked
                    FreefallService.instance?.updateOverlayChip(checked)
                }
            }
            addView(chipCheck)
        })

        addView(card {
            addView(textView("Permission checklist", 12f, MUTED, bold = true).apply {
                setPadding(0, 0, 0, d(6))
            })
            addView(permRow("mic", "Microphone", "Required for push-to-talk (24 kHz audio)", "Grant") {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            })
            addView(permRow("overlay", "Display over other apps", "Voice bubble, confirmations and visual annotations", "Grant") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
            addView(permRow("a11y", "Accessibility service", "Reads the interface, captures the screen on supported Android versions, and enables interaction. Sideloaded apps may need restricted settings enabled.", "Open settings") {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            })
            addView(permRow("sms", "SMS", "Required for native SMS sending", "Grant") {
                requestPermissions(arrayOf(Manifest.permission.SEND_SMS), REQ_SMS)
            })
            addView(permRow("writesettings", "Modify system settings", "Required for native brightness control", "Grant") {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")),
                )
            })
            addView(permRow("notif", "Notifications", "Foreground service notification", "Grant") {
                if (Build.VERSION.SDK_INT >= 33) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
                } else {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                }
            })
            addView(permRow(
                "battery",
                "Background operation",
                "Allows Primus to keep running in the background. Some devices require additional auto-start settings.",
                "Open settings",
            ) {
                val pm = getSystemService(PowerManager::class.java)
                if (pm?.isIgnoringBatteryOptimizations(packageName) == true) {
                    toast("Battery optimization is disabled")
                    AgentBus.log("Background operation: battery optimization is disabled")
                    updatePerms()
                } else {
                    val direct = Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName"),
                    )
                    try {
                        startActivity(direct)
                    } catch (_: Throwable) {
                        runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
                    }
                }
            })
            addView(permRow(
                "autostart",
                "Auto-start and background activity",
                "Allow Primus to auto-start and run in the background in system settings.",
                "Open settings",
            ) { openStartupSettings() })
            addView(permRow(
                "tile",
                "Quick Settings tile",
                "Pause or resume voice features from Android Quick Settings.",
                "Add",
            ) {
                if (Build.VERSION.SDK_INT >= 33) {
                    val sbm = getSystemService(android.app.StatusBarManager::class.java)
                    val ok = runCatching {
                        sbm?.requestAddTileService(
                            ComponentName(this@MainActivity, FreehandTileService::class.java),
                            "Primus Voice",
                            android.graphics.drawable.Icon.createWithResource(this@MainActivity, R.drawable.ic_stat),
                            mainExecutor,
                        ) {}
                        true
                    }.getOrDefault(false)
                    if (!ok) runCatching { startActivity(Intent("android.settings.QUICK_SETTINGS_TILES")) }
                    toast("Confirm adding the Primus Voice tile.")
                } else {
                    runCatching { startActivity(Intent("android.settings.QUICK_SETTINGS_TILES")) }
                    toast("Add the Primus Voice tile manually.")
                }
            })
            addView(permRow(
                "blocked",
                "Protected apps",
                "Selected apps are excluded from screen reading, capture and control. Consider adding banking and password apps.",
                "Settings",
            ) { showBlockedAppsDialog() })
            addView(permRow(
                "priv",
                "Root / Shizuku · optional",
                "Optional fallback for input and gestures when Root or Shizuku is available.",
                "Check / grant",
            ) {
                Thread {
                    val mode = PrivilegedShell.mode(true)
                    val alive = mode == PrivilegedShell.Mode.NONE && PrivilegedShell.shizukuAlive()
                    val st = PrivilegedShell.statusText(this@MainActivity)
                    runOnUiThread {
                        when {
                            mode != PrivilegedShell.Mode.NONE -> {
                                if (mode == PrivilegedShell.Mode.SHIZUKU) {
                                    PrivilegedShell.init(applicationContext)
                                    val ok = PrivilegedShell.waitForShizukuService(2500)
                                    AgentBus.log("Advanced input: Shizuku · UserService=${if (ok) "Connected" else "Not connected"}")
                                } else {
                                    val idOut = PrivilegedShell.exec("id")?.trim()?.take(120)
                                    AgentBus.log("Advanced input: Root · exec(id)=${idOut ?: "failed"}")
                                }
                                toast(st)
                            }
                            alive -> {
                                toast("Allow Primus in the Shizuku prompt.")
                                runCatching { Shizuku.requestPermission(REQ_SHIZUKU) }
                            }
                            else -> {
                                toast("No Root or Shizuku service detected")
                                AgentBus.log("Advanced input: Root or Shizuku not detected")
                            }
                        }
                        updatePerms()
                    }
                }.apply { isDaemon = true; start() }
            })
            addView(textView("Alarms, timers, calls, URLs, navigation, sharing, volume and flashlight do not need extra permissions.", 11f, MUTED).apply {
                setPadding(0, d(8), 0, 0)
            })
        })
    }

    // ------------------------------------------------------------ Log tab

    private fun screenLog(): View = screen {
        addView(card {
            addView(textView("Task history · tap a task for its progress, actions and status history", 13f, TEXT, bold = true))
            addView(action("Stop current task", Color.parseColor("#FCEDEA"), Color.parseColor("#A33E32"), Color.parseColor("#E8C9C3")).apply {
                setOnClickListener {
                    val stopped = FreefallService.instance?.stopCurrentTask() == true
                    toast(if (stopped) "Stop requested" else "No active task to stop")
                }
            })
            taskHistoryText = textView("Tasks created by Primus will appear here.", 12f, MUTED).apply {
                setPadding(0, d(8), 0, d(8))
                setOnClickListener { showTaskHistory() }
            }
            addView(taskHistoryText)
            addView(action("Manage saved memories", ACCENT_SOFT, ACCENT, BORDER).apply {
                setOnClickListener { showMemoryManager() }
            })
        })
        addView(card {
            addView(textView("Activity", 12f, MUTED, bold = true).apply { setPadding(0, 0, 0, d(6)) })
            val exportBtn = action("Export activity log", ACCENT_SOFT, Color.WHITE, ACCENT).apply {
                setOnClickListener {
                    val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE)
                        .setType("text/plain")
                        .putExtra(Intent.EXTRA_TITLE, "freehand-log-${System.currentTimeMillis()}.txt")
                    runCatching { startActivityForResult(i, REQ_EXPORT_LOG) }
                }
            }
            addView(exportBtn, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = d(8) })
            logText = textView("", 11f, Color.parseColor("#625E56")).apply {
                typeface = Typeface.MONOSPACE
                setLineSpacing(0f, 1.15f)
                setTextIsSelectable(true)
            }
            addView(logText)
        })
        if (logBuffer.isEmpty()) logBuffer.append("Ready. Grant the required permissions, then tap Start.\n")
        logText.text = logBuffer
    }


    // ------------------------------------------------------------ user-approved file management (Phase 6)

    private fun refreshFileHistory() {
        if (::fileHistoryText.isInitialized) {
            fileHistoryText.text = FileOperationJournal.history(this, prefs.fileTreeUri)
                .ifEmpty { listOf("No file operations recorded yet.") }.joinToString("\n")
        }
    }

    private fun fileDirectoryPath(directory: Uri, ancestors: List<Uri>): String {
        return (ancestors + directory).drop(1).mapNotNull { uri ->
            runCatching {
                contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            }.getOrNull()
        }.joinToString("/")
    }

    private fun showFileUndo() {
        val tree = runCatching { Uri.parse(prefs.fileTreeUri) }.getOrNull()
        if (tree == null || prefs.fileTreeUri.isBlank()) {
            toast("Choose an approved folder first")
            return
        }
        val record = FileOperationJournal.latestUndo(this, tree.toString())
        if (record == null) {
            toast("There is no recent reversible change to undo")
            return
        }
        val label = record.optString("operation") + " · " + record.optString("path")
        android.app.AlertDialog.Builder(this)
            .setTitle("Undo file change?")
            .setMessage("Undo $label? This only reverses the latest reversible operation. Deleted files cannot be restored by this action.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Undo") { _, _ ->
                runCatching {
                    AndroidFileManager.executeTool(this, contentResolver, tree, "undo")
                }.onSuccess {
                    toast(it)
                    refreshFileHistory()
                }.onFailure { toast(it.message ?: "Could not undo the change") }
            }.show()
    }

    private fun showFileManager() {
        val saved = prefs.fileTreeUri
        if (saved.isBlank()) {
            pickFileFolder()
            return
        }
        val tree = runCatching { Uri.parse(saved) }.getOrNull()
        if (tree == null) {
            prefs.fileTreeUri = ""
            pickFileFolder()
            return
        }
        val root = runCatching {
            DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        }.getOrElse {
            prefs.fileTreeUri = ""
            pickFileFolder()
            return
        }
        showFileDirectory(tree, root, emptyList())
    }

    private fun pickFileFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        runCatching { startActivityForResult(intent, REQ_PICK_FOLDER) }
            .onFailure { toast("This device does not provide folder access.") }
    }

    private fun showFileDirectory(tree: Uri, directory: Uri, ancestors: List<Uri>) {
        val entries = runCatching {
            AndroidFileManager.listChildren(contentResolver, tree, directory)
        }.getOrElse {
            toast("Could not read this folder: ${it.message ?: "access denied"}")
            return
        }
        val folderName = runCatching {
            contentResolver.query(directory, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else "Approved folder"
            }
        }.getOrNull() ?: "Approved folder"
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(8), d(16), 0)
        }
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        controls.addView(action("New file", ACCENT_SOFT, ACCENT, BORDER).apply {
            setOnClickListener { showCreateTextFile(directory, tree, ancestors) }
        }, LinearLayout.LayoutParams(0, d(42), 1f))
        controls.addView(action("New folder", Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
            setOnClickListener { showCreateFolder(directory, tree, ancestors) }
        }, LinearLayout.LayoutParams(0, d(42), 1f).apply { marginStart = d(6) })
        controls.addView(action("Change", Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
            setOnClickListener { pickFileFolder() }
        }, LinearLayout.LayoutParams(0, d(42), 1f).apply { marginStart = d(6) })
        layout.addView(controls)
        val search = EditText(this).apply {
            hint = "Search this folder"
            setSingleLine(true)
        }
        layout.addView(search)
        val list = ListView(this)
        val visibleEntries = ArrayList(entries)
        val adapter = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, ArrayList())
        list.adapter = adapter
        fun refreshFiles(query: String) {
            val q = query.trim().lowercase()
            visibleEntries.clear()
            visibleEntries.addAll(entries.filter { it.name.lowercase().contains(q) })
            adapter.clear()
            adapter.addAll(visibleEntries.map { entry ->
                val prefix = if (entry.isDirectory) "📁  " else "📄  "
                prefix + entry.name + if (entry.size != null && !entry.isDirectory) "  ·  " + android.text.format.Formatter.formatFileSize(this, entry.size) else ""
            })
            adapter.notifyDataSetChanged()
        }
        refreshFiles("")
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refreshFiles(s?.toString().orEmpty())
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        layout.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(310)))
        list.setOnItemClickListener { _, _, position, _ ->
            val entry = visibleEntries.getOrNull(position) ?: return@setOnItemClickListener
            if (entry.isDirectory) {
                showFileDirectory(tree, entry.uri, ancestors + directory)
            } else {
                showFileActions(entry, tree, directory, ancestors)
            }
        }
        list.setOnItemLongClickListener { _, _, position, _ ->
            visibleEntries.getOrNull(position)?.let { showFileActions(it, tree, directory, ancestors) }
            true
        }
        val revoke = action("Revoke folder access", Color.parseColor("#FCEDEA"), Color.parseColor("#A33E32"), Color.parseColor("#E8C9C3"))
        layout.addView(revoke, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(40)).apply {
            topMargin = d(6)
        })
        val dialog = android.app.AlertDialog.Builder(this)
            .setTitle(folderName)
            .setView(layout)
            .setNeutralButton(if (ancestors.isNotEmpty()) "Up" else "Change folder") { _, _ ->
                if (ancestors.isNotEmpty()) showFileDirectory(tree, ancestors.last(), ancestors.dropLast(1))
                else pickFileFolder()
            }
            .setNegativeButton("Close", null)
            .create()
        revoke.setOnClickListener {
            FreefallService.instance?.cancelPendingFileRequests()
            val grant = contentResolver.persistedUriPermissions.firstOrNull { it.uri == tree }
            val flags = (if (grant?.isReadPermission == true) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                (if (grant?.isWritePermission == true) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
            if (flags != 0) runCatching { contentResolver.releasePersistableUriPermission(tree, flags) }
            prefs.fileTreeUri = ""
            if (::fileAccessStatus.isInitialized) fileAccessStatus.text = "No folder has been approved yet."
            dialog.dismiss()
            toast("Folder access revoked")
        }
        dialog.show()
    }

    private fun showFileActions(entry: AndroidFileManager.Entry, tree: Uri, directory: Uri, ancestors: List<Uri>) {
        val actions = when {
            entry.isDirectory -> arrayOf("Rename", "Delete")
            (AndroidFileManager.isPreviewableText(entry) || AndroidDocumentProcessor.canRead(entry.name, entry.mimeType)) -> arrayOf("Preview", "Open with another app", "Rename", "Delete")
            else -> arrayOf("Open with another app", "Rename", "Delete")
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(entry.name)
            .setItems(actions) { _, selected ->
                val action = actions[selected]
                when (action) {
                    "Preview" -> {
                        val cancelled = java.util.concurrent.atomic.AtomicBoolean(false)
                        val loading = android.app.AlertDialog.Builder(this)
                            .setTitle(entry.name)
                            .setMessage("Preparing preview on this device…")
                            .setNegativeButton("Cancel", null)
                            .create()
                        loading.setOnDismissListener { cancelled.set(true) }
                        loading.show()
                        Thread {
                            val preview = runCatching {
                                if (AndroidFileManager.isPreviewableText(entry)) AndroidFileManager.readText(contentResolver, entry.uri)
                                else AndroidDocumentProcessor.read(contentResolver, entry.uri, entry.name, entry.mimeType)
                            }
                            runOnUiThread {
                                if (cancelled.get() || isFinishing || isDestroyed || !foreground) return@runOnUiThread
                                loading.dismiss()
                                preview.onSuccess { content ->
                                    val body = TextView(this).apply {
                                        text = content
                                        setTextIsSelectable(true)
                                        setPadding(d(16), d(12), d(16), d(12))
                                        typeface = Typeface.MONOSPACE
                                        textSize = 12f
                                    }
                                    val scroll = ScrollView(this).apply { addView(body) }
                                    android.app.AlertDialog.Builder(this).setTitle(entry.name)
                                        .setView(scroll).setPositiveButton("Close", null).show()
                                }.onFailure { toast(it.message ?: "Could not preview file") }
                            }
                        }.start()
                    }
                    "Open with another app" -> runCatching {
                        startActivity(AndroidFileManager.openIntent(entry.uri, entry.mimeType))
                    }.onFailure { toast("No app can open this file.") }
                    "Rename" -> {
                        val field = EditText(this).apply {
                            setText(entry.name)
                            setSelection(text.length)
                        }
                        android.app.AlertDialog.Builder(this).setTitle("Rename item").setView(field)
                            .setMessage("The item stays in its current approved folder.")
                            .setPositiveButton("Rename") { _, _ ->
                                runCatching { AndroidFileManager.rename(contentResolver, entry.uri, field.text.toString()) }
                                    .onSuccess {
                                        val oldPath = listOf(fileDirectoryPath(directory, ancestors), entry.name).filter { it.isNotBlank() }.joinToString("/")
                                        val parentPath = oldPath.substringBeforeLast("/", "")
                                        val newPath = if (parentPath.isBlank()) field.text.toString().trim() else "$parentPath/${field.text.toString().trim()}"
                                        FileOperationJournal.record(this, tree.toString(), "rename", oldPath, field.text.toString().trim(), "rename", newPath, entry.name)
                                        refreshFileHistory()
                                        showFileDirectory(tree, directory, ancestors)
                                        toast("Renamed")
                                    }
                                    .onFailure { toast(it.message ?: "Rename failed") }
                            }.setNegativeButton("Cancel", null).show()
                    }
                    "Delete" -> android.app.AlertDialog.Builder(this)
                        .setTitle("Delete permanently?")
                        .setMessage(
                            "Delete “${entry.name}” from the selected storage provider? This may permanently remove the item. " +
                                (if (entry.isDirectory) "Its contents may be removed too. " else "") +
                                "A recycle bin is provider-dependent; Primus cannot promise recovery."
                        )
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            runCatching { AndroidFileManager.delete(contentResolver, entry.uri) }
                                .onSuccess { deleted ->
                                    if (deleted) {
                                        val path = listOf(fileDirectoryPath(directory, ancestors), entry.name).filter { it.isNotBlank() }.joinToString("/")
                                        FileOperationJournal.record(this, tree.toString(), "delete", path)
                                        refreshFileHistory()
                                        toast("Deleted ${entry.name}")
                                        showFileDirectory(tree, directory, ancestors)
                                    } else toast("The provider did not delete this item.")
                                }
                                .onFailure { toast(it.message ?: "Delete failed") }
                        }.show()
                }
            }.show()
    }

    private fun showCreateTextFile(directory: Uri, tree: Uri, ancestors: List<Uri>) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(18), d(8), d(18), 0)
        }
        val name = EditText(this).apply { hint = "example.txt"; setSingleLine(true) }
        val content = EditText(this).apply {
            hint = "File contents"
            minLines = 4
            maxLines = 8
            gravity = Gravity.TOP
        }
        layout.addView(name)
        layout.addView(content)
        android.app.AlertDialog.Builder(this).setTitle("Create text file").setView(layout)
            .setMessage("Creates a new file in the currently approved folder. Supported exports: TXT, Markdown, CSV, JSON, XML, PDF, DOCX, XLSX and PPTX. Office exports are simple text/table-based documents.")
            .setPositiveButton("Create") { _, _ ->
                val filename = name.text.toString().trim()
                val mime = when (filename.substringAfterLast('.', "").lowercase()) {
                    "md" -> "text/markdown"
                    "csv" -> "text/csv"
                    "json" -> "application/json"
                    "xml" -> "application/xml"
                    "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                    "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
                    "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
                    "pdf" -> "application/pdf"
                    "png" -> "image/png"
                    "jpg", "jpeg" -> "image/jpeg"
                    else -> "text/plain"
                }
                runCatching { AndroidFileManager.createTextFile(this, contentResolver, directory, filename, content.text.toString(), mime) }
                    .onSuccess {
                        val path = listOf(fileDirectoryPath(directory, ancestors), filename).filter { it.isNotBlank() }.joinToString("/")
                        FileOperationJournal.record(this, tree.toString(), "create", path, undoOperation = "delete", undoPath = path)
                        refreshFileHistory()
                        toast("File created")
                        showFileDirectory(tree, directory, ancestors)
                    }
                    .onFailure { toast(it.message ?: "Could not create file") }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun showCreateFolder(directory: Uri, tree: Uri, ancestors: List<Uri>) {
        val name = EditText(this).apply { hint = "Folder name"; setSingleLine(true) }
        android.app.AlertDialog.Builder(this).setTitle("Create folder").setView(name)
            .setPositiveButton("Create") { _, _ ->
                runCatching { AndroidFileManager.createFolder(contentResolver, directory, name.text.toString()) }
                    .onSuccess {
                        val path = listOf(fileDirectoryPath(directory, ancestors), name.text.toString().trim()).filter { it.isNotBlank() }.joinToString("/")
                        FileOperationJournal.record(this, tree.toString(), "mkdir", path, undoOperation = "delete", undoPath = path)
                        refreshFileHistory()
                        toast("Folder created")
                        showFileDirectory(tree, directory, ancestors)
                    }
                    .onFailure { toast(it.message ?: "Could not create folder") }
            }.setNegativeButton("Cancel", null).show()
    }

    // ------------------------------------------------------------ helpers

    private fun card(build: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(CARD, 16f, CARD_STROKE)
            setPadding(d(14), d(12), d(14), d(12))
            build()
        }.also { c ->
            c.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = d(12) }
        }

    private fun linearRow(build: LinearLayout.() -> Unit): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            build()
        }.also { c ->
            c.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = d(12) }
        }

    private fun fieldLabel(text: String): TextView =
        textView(text, 11f, MUTED).apply { setPadding(0, d(8), 0, d(4)) }

    private fun field(value: String, hint: String, secret: Boolean = false, multiLine: Boolean = false): EditText =
        EditText(this).apply {
            setText(value)
            setHint(hint)
            setHintTextColor(MUTED)
            setTextColor(TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            inputType = when {
                multiLine -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                secret -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else -> InputType.TYPE_CLASS_TEXT
            }
            if (multiLine) {
                minLines = 2
                maxLines = 6
            } else {
                isSingleLine = true
                setSelection(text.length)
            }
            background = rounded(FIELD, 10f, BORDER)
            setPadding(d(12), d(9), d(12), d(9))
        }

    private fun renderModeDesc(mode: Mode) {
        modeDesc.text = when (mode) {
            Mode.DRY_RUN -> "Preview mode: Primus returns a plan but does not perform actions."
            Mode.BACKGROUND -> "Background mode: uses accessibility actions such as tapping nodes, entering text, scrolling and opening apps. Accessibility must be enabled."
            Mode.DRIVE -> "Drive mode: allows real taps, long presses, swipes and text entry. Consent and Accessibility are required."
            Mode.GUIDE -> "Guide mode: explains and annotates. Action commands are rejected."
        }
    }

    private fun permRow(key: String, title: String, detail: String, btnLabel: String, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, d(6), 0, d(6))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(textView(title, 14f, TEXT, bold = true))
        col.addView(textView(detail, 11f, MUTED))
        val status = textView("…", 12f, MUTED, bold = true)
        permStatus[key] = status
        col.addView(status)
        val btn = action(btnLabel, Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
            setOnClickListener { onClick() }
        }
        row.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = d(8)
        })
        return row
    }

    // ------------------------------------------------------------ permissions

    private fun accessibilityEnabled(): Boolean {
        val setting = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        val cn = ComponentName(this, FreefallAccessibilityService::class.java)
        val full = cn.flattenToString()
        val short = cn.flattenToShortString()
        return setting.split(':').any { it.equals(full, true) || it.equals(short, true) }
    }

    private fun setPerm(key: String, ok: Boolean, optionalMissing: Boolean = false) {
        val s = permStatus[key] ?: return
        when {
            ok -> {
                s.text = "✓ Granted"
                s.setTextColor(OK_GREEN)
            }
            optionalMissing -> {
                s.text = "Not enabled · optional"
                s.setTextColor(MUTED)
            }
            else -> {
                s.text = "Not granted"
                s.setTextColor(WARN)
            }
        }
    }

    private fun updateSetupCard() {
        if (!::setupHint.isInitialized) return
        val missing = ArrayList<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) missing += "Microphone"
        if (!(FreefallAccessibilityService.isReady() || accessibilityEnabled())) missing += "Accessibility"
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) missing += "Notifications"
        val power = getSystemService(PowerManager::class.java)
        if (power?.isIgnoringBatteryOptimizations(packageName) != true) missing += "Battery optimization"
        if (PrivilegedShell.mode() == PrivilegedShell.Mode.NONE) missing += "Shizuku / Root · optional"
        if (missing.isEmpty()) {
            setupHint.text = "✓ Required permissions and background operation are ready"
            setupHint.setTextColor(OK_GREEN)
        } else {
            setupHint.text = "${missing.size} items to review: ${missing.joinToString(", ")}"
            setupHint.setTextColor(WARN)
        }
    }

    private fun showBlockedAppsDialog() {
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
                label to pkg
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }
        if (apps.isEmpty()) {
            toast("No installed apps are available.")
            return
        }
        val labels = apps.map { it.first }.toTypedArray()
        val checked = BooleanArray(apps.size) { apps[it].second in prefs.blockedApps }
        android.app.AlertDialog.Builder(this)
            .setTitle("Protected apps")
            .setMultiChoiceItems(labels, checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Save") { _, _ ->
                prefs.blockedApps = apps.mapIndexedNotNull { i, p -> if (checked[i]) p.second else null }.toSet()
                AgentBus.log("Protected apps: ${prefs.blockedApps.size} selected")
                updatePerms()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun openStartupSettings() {
        val pm = packageManager
        val candidates = listOf(
            Intent().setComponent(ComponentName(
                "com.hihonor.systemmanager",
                "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            )),
            Intent().setComponent(ComponentName(
                "com.huawei.systemmanager",
                "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
            )),
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")),
        )
        val intent = candidates.firstOrNull { runCatching { it.resolveActivity(pm) != null }.getOrDefault(false) }
            ?: candidates.last()
        runCatching { startActivity(intent) }
        AgentBus.log("Background operation: opened auto-start settings")
    }

    private fun updatePerms() {
        setPerm("mic", checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        setPerm("overlay", Settings.canDrawOverlays(this))
        setPerm("a11y", FreefallAccessibilityService.isReady() || accessibilityEnabled())
        setPerm("sms", checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED)
        setPerm("writesettings", Settings.System.canWrite(this))
        val notifOk = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        setPerm("notif", notifOk, optionalMissing = true)
        val power = getSystemService(PowerManager::class.java)
        setPerm("battery", power?.isIgnoringBatteryOptimizations(packageName) == true, optionalMissing = true)
        permStatus["autostart"]?.let { s ->
            s.text = "Managed in system settings"
            s.setTextColor(MUTED)
        }
        permStatus["blocked"]?.let { s ->
            val n = prefs.blockedApps.size
            s.text = if (n == 0) "Not configured" else "$n apps protected"
            s.setTextColor(if (n == 0) MUTED else OK_GREEN)
        }
        permStatus["tile"]?.let { s ->
            s.text = "Can be added from Quick Settings"
            s.setTextColor(MUTED)
        }
        updateSetupCard()
        Thread {
            val priv = PrivilegedShell.mode()
            val alive = priv == PrivilegedShell.Mode.NONE && PrivilegedShell.shizukuAlive()
            runOnUiThread {
                permStatus["priv"]?.let { s ->
                    when (priv) {
                        PrivilegedShell.Mode.ROOT -> {
                            s.text = "✓ Enabled · Root"
                            s.setTextColor(OK_GREEN)
                        }
                        PrivilegedShell.Mode.SHIZUKU -> {
                            s.text = "✓ Enabled · Shizuku"
                            s.setTextColor(OK_GREEN)
                        }
                        PrivilegedShell.Mode.NONE -> {
                            s.text = if (alive) "Shizuku Running（Not granted）" else "Not detected · optional"
                            s.setTextColor(MUTED)
                        }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        updatePerms()
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        if (requestCode == REQ_MIC) {
            AgentBus.log(if (granted) "Microphone permission granted" else "Microphone permission denied: push-to-talk is unavailable")
        } else if (requestCode == REQ_SMS) {
            AgentBus.log(if (granted) "SMS permission granted" else "SMS permission denied: native SMS actions are unavailable")
        }
    }

    // ------------------------------------------------------------ actions

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun selectedMode(): Mode {
        val rb = modeGroup.findViewById<RadioButton>(modeGroup.checkedRadioButtonId)
        return rb?.tag as? Mode ?: Mode.DRY_RUN
    }

    private fun startFlow() {
        val url = urlInput.text.toString().trim()
        if (!url.startsWith("ws://") && !url.startsWith("wss://")) {
            toast("Brain endpoint must start with ws:// or wss://")
            return
        }
        prefs.brainUrl = url
        val mode = selectedMode()
        prefs.mode = mode
        prefs.driveConsent = consentCheck.isChecked
        prefs.speakReplies = speakCheck.isChecked
        saveBrainSettings()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("Grant microphone permission first")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        if (mode == Mode.DRIVE && !consentCheck.isChecked) {
            toast("Drive mode requires explicit consent")
            return
        }
        if ((mode == Mode.BACKGROUND || mode == Mode.DRIVE) && !(FreefallAccessibilityService.isReady() || accessibilityEnabled())) {
            AgentBus.log("Accessibility is not enabled. Tap, text-entry and scroll commands will be rejected.")
        }
        if (mode == Mode.DRIVE && !Settings.canDrawOverlays(this)) {
            AgentBus.log("Overlay permission is missing. Confirmation prompts and annotations will not be displayed; risky actions will be rejected.")
        }
        val a11yCapture = FreefallAccessibilityService.isReady()
        val shizukuCapture = !a11yCapture && PrivilegedShell.mode() == PrivilegedShell.Mode.SHIZUKU &&
            PrivilegedShell.waitForShizukuService(1500)
        if (a11yCapture || shizukuCapture) {
            showScreenCaptureDisclosure {
                AgentBus.log(if (a11yCapture) "Using accessibility capture; separate screen-recording permission is not needed." else "Using Shizuku UI automation capture; separate screen-recording permission is not needed.")
                startAgentWithoutProjection()
            }
            return
        }
        showScreenCaptureDisclosure {
            val mpm = getSystemService(MediaProjectionManager::class.java)
            @Suppress("DEPRECATION")
            startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
        }
    }

    private fun showScreenCaptureDisclosure(onContinue: () -> Unit) {
        android.app.AlertDialog.Builder(this)
            .setTitle("Allow Primus to inspect your screen?")
            .setMessage(
                "While a Primus session is running, screen frames are captured so the assistant can understand the app and the task. Frames are sent to the brain/model configured in Settings; depending on that provider, screen content may leave this device. You can stop the session at any time.\n\n" +
                    "Screen inspection does not grant permission to tap, type or control apps. Computer interaction is governed separately by the Safety mode and Drive consent. Sensitive apps on your blocklist remain excluded."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Continue") { _, _ -> onContinue() }
            .show()
    }

    private fun startAgentWithoutProjection() {
        val i = Intent(this, FreefallService::class.java)
            .setAction(FreefallService.ACTION_START)
            .putExtra(FreefallService.EXTRA_URL, prefs.brainUrl)
            .putExtra(FreefallService.EXTRA_MODE, prefs.mode.wire)
            .putExtra(FreefallService.EXTRA_CONSENT, prefs.driveConsent)
            .putExtra(FreefallService.EXTRA_SPEAK, prefs.speakReplies)
        startForegroundService(i)
    }

    @Deprecated("Activity result API not used to keep the project free of AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_FOLDER) {
            if (resultCode == RESULT_OK && data?.data != null) {
                val tree = data.data!!
                runCatching {
                    val grantFlags = data.flags and (
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    require(grantFlags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0) {
                        "The folder picker did not grant read access."
                    }
                    contentResolver.takePersistableUriPermission(tree, grantFlags)
                    FreefallService.instance?.cancelPendingFileRequests()
                    val previous = prefs.fileTreeUri
                    if (previous.isNotBlank() && previous != tree.toString()) {
                        val previousUri = Uri.parse(previous)
                        val previousGrant = contentResolver.persistedUriPermissions.firstOrNull { it.uri == previousUri }
                        val previousFlags = (if (previousGrant?.isReadPermission == true) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                            (if (previousGrant?.isWritePermission == true) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                        if (previousFlags != 0) runCatching {
                            contentResolver.releasePersistableUriPermission(previousUri, previousFlags)
                        }
                    }
                    prefs.fileTreeUri = tree.toString()
                    if (::fileAccessStatus.isInitialized) fileAccessStatus.text =
                        "A folder grant is saved on this device. You can change or revoke it at any time."
                    toast("Folder access granted")
                    showFileManager()
                }.onFailure { error ->
                    toast("Could not retain folder access: ${error.message ?: "permission error"}")
                }
            }
            return
        }
        if (requestCode == REQ_EXPORT_LOG) {
            if (resultCode == RESULT_OK && data?.data != null) {
                Thread {
                    val ok = runCatching {
                        val text = File(filesDir, "freefall.log").takeIf { it.isFile }?.readText()
                            ?: logBuffer.toString()
                        contentResolver.openOutputStream(data.data!!)?.use { it.write(text.toByteArray()) }
                            ?: error("Could not open the output stream")
                    }.isSuccess
                    runOnUiThread {
                        toast(if (ok) "Activity log exported" else "Could not export activity log")
                        AgentBus.log(if (ok) "Activity log exported" else "Could not export activity log")
                    }
                }.apply { isDaemon = true; start() }
            }
            return
        }
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            AgentBus.log("Screen-capture permission was cancelled")
            return
        }
        val i = Intent(this, FreefallService::class.java)
            .setAction(FreefallService.ACTION_START)
            .putExtra(FreefallService.EXTRA_RESULT_CODE, resultCode)
            .putExtra(FreefallService.EXTRA_RESULT_DATA, data)
            .putExtra(FreefallService.EXTRA_URL, prefs.brainUrl)
            .putExtra(FreefallService.EXTRA_MODE, prefs.mode.wire)
            .putExtra(FreefallService.EXTRA_CONSENT, prefs.driveConsent)
            .putExtra(FreefallService.EXTRA_SPEAK, prefs.speakReplies)
        startForegroundService(i)
    }

    private fun sendTyped() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        val svc = FreefallService.instance
        if (svc == null || !AgentBus.state.running) {
            toast("Tap Start first")
            return
        }
        val now = System.currentTimeMillis()
        val conversation = store.getConversation(currentConversationId) ?: store.ensureConversation().also {
            currentConversationId = it.id
            prefs.activeConversationId = it.id
        }
        if (store.messagesFor(currentConversationId).isEmpty()) {
            store.saveConversation(conversation.copy(title = t.take(42).ifBlank { "New conversation" }))
        }
        store.appendMessage(AssistantMessage(UUID.randomUUID().toString(), currentConversationId, MessageRole.USER, t, now))
        renderConversation()
        svc.sendText(t)
        input.setText("")
    }

    private fun createNewConversation() {
        val now = System.currentTimeMillis()
        val conversation = Conversation(UUID.randomUUID().toString(), "New conversation", now, now)
        store.saveConversation(conversation)
        currentConversationId = conversation.id
        prefs.activeConversationId = conversation.id
        renderConversation()
        toast("New conversation")
    }

    private fun renderConversation() {
        if (!::chatTranscript.isInitialized) return
        val messages = store.messagesFor(currentConversationId)
        chatTranscript.text = if (messages.isEmpty()) {
            "A fresh start. Send a message or speak to Primus."
        } else {
            messages.takeLast(80).joinToString("\n\n") { message ->
                val speaker = when (message.role) {
                    MessageRole.USER -> "You"
                    MessageRole.ASSISTANT -> "Primus"
                    MessageRole.TOOL -> "Activity"
                    MessageRole.SYSTEM -> "System"
                }
                "$speaker\n${message.content}"
            }
        }
    }

    private fun showConversationHistory() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(18), d(8), d(18), 0)
        }
        val search = EditText(this).apply {
            hint = "Search conversations"
            setSingleLine(true)
        }
        val list = ListView(this)
        layout.addView(search)
        layout.addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(360)))
        val rows = ArrayList<Conversation>()
        val adapter = ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, ArrayList())
        list.adapter = adapter
        fun refresh(query: String) {
            val q = query.trim().lowercase()
            rows.clear()
            rows.addAll(store.listConversations().filter { conversation ->
                q.isEmpty() || conversation.title.lowercase().contains(q) ||
                    store.messagesFor(conversation.id).any { it.content.lowercase().contains(q) }
            })
            adapter.clear()
            adapter.addAll(rows.map { it.title })
            adapter.notifyDataSetChanged()
        }
        fun actions(selected: Conversation) {
            android.app.AlertDialog.Builder(this)
                .setTitle(selected.title)
                .setItems(arrayOf("Rename", "Delete")) { _, action ->
                    when (action) {
                        0 -> {
                            val field = EditText(this).apply { setText(selected.title); setSelection(text.length) }
                            android.app.AlertDialog.Builder(this).setTitle("Rename conversation").setView(field)
                                .setPositiveButton("Save") { _, _ ->
                                    val title = field.text.toString().trim()
                                    if (title.isNotEmpty()) {
                                        store.saveConversation(selected.copy(title = title, updatedAtEpochMs = System.currentTimeMillis()))
                                        refresh(search.text.toString())
                                    }
                                }.setNegativeButton("Cancel", null).show()
                        }
                        1 -> android.app.AlertDialog.Builder(this).setTitle("Delete conversation?")
                            .setMessage("Its messages will also be deleted from this device.")
                            .setPositiveButton("Delete") { _, _ ->
                                store.deleteConversation(selected.id)
                                if (currentConversationId == selected.id) createNewConversation()
                                refresh(search.text.toString())
                            }.setNegativeButton("Cancel", null).show()
                    }
                }.show()
        }
        list.setOnItemClickListener { _, _, position, _ ->
            val selected = rows.getOrNull(position) ?: return@setOnItemClickListener
            currentConversationId = selected.id
            prefs.activeConversationId = selected.id
            renderConversation()
            toast("Conversation opened")
        }
        list.setOnItemLongClickListener { _, _, position, _ ->
            rows.getOrNull(position)?.let(::actions)
            true
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = refresh(s?.toString().orEmpty())
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        refresh("")
        android.app.AlertDialog.Builder(this).setTitle("Conversation history")
            .setView(layout).setNegativeButton("Close", null).show()
    }

    private fun showMemoryManager() {
        val memories = store.memories()
        val labels = memories.map { it.content }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("Saved memories · " + memories.size)
            .setMessage("Only information you choose is saved. Matching memories may be sent to your configured assistant model with typed requests. Do not save passwords, API keys or other secrets.")
            .setItems(labels) { _, which ->
                val memory = memories[which]
                android.app.AlertDialog.Builder(this)
                    .setTitle("Saved memory")
                    .setItems(arrayOf("Edit", "Delete")) { _, action ->
                        when (action) {
                            0 -> {
                                val field = EditText(this).apply { setText(memory.content); setSelection(text.length) }
                                android.app.AlertDialog.Builder(this).setTitle("Edit memory").setView(field)
                                    .setPositiveButton("Save") { _, _ -> store.updateMemory(memory.id, field.text.toString()) }
                                    .setNegativeButton("Cancel", null).show()
                            }
                            1 -> android.app.AlertDialog.Builder(this).setMessage("Delete this saved memory?")
                                .setPositiveButton("Delete") { _, _ -> store.deleteMemory(memory.id); showMemoryManager() }
                                .setNegativeButton("Keep", null).show()
                        }
                    }.show()
            }
            .setPositiveButton("Add memory") { _, _ ->
                val field = EditText(this).apply { hint = "A fact or preference Primus may remember" }
                android.app.AlertDialog.Builder(this)
                    .setTitle("Save a memory")
                    .setMessage("Only save information you explicitly choose to keep. Avoid passwords and sensitive details.")
                    .setView(field)
                    .setPositiveButton("Save") { _, _ ->
                        val value = field.text.toString().trim()
                        if (value.isNotEmpty()) runCatching { store.addMemory(value) }
                            .onSuccess { toast("Memory saved on this device") }
                            .onFailure { toast("Could not save memory") }
                    }.setNegativeButton("Cancel", null).show()
            }
            .setNegativeButton("Close", null).show()
    }

    private fun showTaskHistory() {
        val tasks = store.tasks()
        if (tasks.isEmpty()) { toast("No task history yet"); return }
        android.app.AlertDialog.Builder(this)
            .setTitle("Task history")
            .setItems(tasks.map { it.goal }.toTypedArray()) { _, which ->
                val task = tasks[which]
                val events = store.taskEvents(task.id)
                val checkpoints = store.taskCheckpoints(task.id)
                val formatter = java.text.DateFormat.getDateTimeInstance()
                val progress = checkpoints.joinToString("\n\n") { step ->
                    val time = formatter.format(java.util.Date(step.createdAtEpochMs))
                    val state = step.status.replace('_', ' ')
                    buildString {
                        append("• ").append(step.label).append("  [").append(state).append("]")
                        append("\n").append(time)
                        step.detail?.takeIf { it.isNotBlank() }?.let { append("\n").append(it) }
                    }
                }
                val timeline = events.joinToString("\n\n") {
                    it.status.name.lowercase().replace('_', ' ') + " · " + formatter.format(java.util.Date(it.createdAtEpochMs)) +
                        (it.summary?.takeIf { value -> value.isNotBlank() }?.let { value -> "\n" + value } ?: "")
                }
                val details = buildString {
                    append("Status: ").append(task.status.name.lowercase().replace('_', ' '))
                    task.resultSummary?.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
                    if (progress.isNotBlank()) append("\n\nProgress and actions\n").append(progress)
                    if (timeline.isNotBlank()) append("\n\nStatus history\n").append(timeline)
                }
                android.app.AlertDialog.Builder(this)
                    .setTitle(task.goal)
                    .setMessage(details.ifBlank { "No execution details recorded yet." })
                    .setPositiveButton("Close", null)
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun renderTaskHistory() {
        if (!::taskHistoryText.isInitialized) return
        val tasks = store.tasks()
        taskHistoryText.text = if (tasks.isEmpty()) "Tasks created by Primus will appear here."
        else tasks.take(20).joinToString("\n\n") {
            "• ${it.status.name.lowercase().replace('_', ' ')} — ${it.goal}\n  ${it.resultSummary.orEmpty()}"
        }
    }

    // ------------------------------------------------------------ AgentBus

    override fun onState(state: AgentBus.State) {
        headerStatus.text = if (state.running) "Running" else "Offline"
        headerStatus.setTextColor(
            when {
                !state.running -> MUTED
                state.label == "Paused" || state.label == "Waiting for you" -> WARN
                else -> OK_GREEN
            },
        )
        statusText.text = if (state.running) {
            state.label + (state.detail?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
        } else {
            "Offline"
        }
        statusText.setTextColor(
            when {
                !state.running -> MUTED
                state.label == "Paused" || state.label == "Waiting for you" -> WARN
                state.label == "Listening" || state.label == "Working" || state.label == "Thinking" || state.label == "Speaking" -> OK_GREEN
                else -> TEXT
            },
        )
        val info = buildList {
            state.session?.takeIf { it.isNotBlank() }?.let { add("Session $it") }
            state.info?.takeIf { it.isNotBlank() }?.let { add(it) }
            state.error?.takeIf { it.isNotBlank() }?.let { add("⚠ $it") }
        }.joinToString("\n").ifEmpty { "Service is not running" }
        infoText.text = info
        startBtn.text = when {
            !state.running -> "Start"
            state.paused -> "Resume"
            else -> "Pause"
        }
        startBtn.background = rounded(
            if (state.running && !state.paused) Color.parseColor("#F1EFE9") else ACCENT,
            12f,
            if (state.running && !state.paused) BORDER else null,
        )
        startBtn.alpha = 1f
        stopBtn.alpha = if (state.running) 1f else 0.45f
        stopBtn.isEnabled = state.running
        pttBtn.alpha = if (state.running) 1f else 0.55f
        continuousBtn.alpha = if (state.running) 1f else 0.55f
        continuousBtn.isEnabled = state.running
        continuousBtn.text = if (state.continuous) "Continuous · On" else "Continuous · Off"
        continuousBtn.setTextColor(if (state.continuous) Color.WHITE else TEXT)
        continuousBtn.background = rounded(if (state.continuous) ACCENT_SOFT else Color.parseColor("#F1EFE9"), 12f, if (state.continuous) ACCENT else BORDER)
        wakeBtn.alpha = if (state.running) 1f else 0.55f
        wakeBtn.isEnabled = state.running
        wakeBtn.text = if (state.wake) "Wake word · On" else "Wake word · Off"
        wakeBtn.setTextColor(if (state.wake) Color.WHITE else TEXT)
        wakeBtn.background = rounded(if (state.wake) ACCENT_SOFT else Color.parseColor("#F1EFE9"), 12f, if (state.wake) ACCENT else BORDER)
        input.isEnabled = state.running
        sendBtn.alpha = if (state.running) 1f else 0.45f
    }

    override fun onLog(line: String) {
        logBuffer.append(line).append('\n')
        if (logBuffer.length > 9000) logBuffer.delete(0, logBuffer.length - 6500)
        logText.text = logBuffer
        if (line.contains("说：") || line == "Voice transcript saved to conversation") renderConversation()
        if (line.contains("任务 ") || line.contains("Stop requested for task")) renderTaskHistory()
    }
}
