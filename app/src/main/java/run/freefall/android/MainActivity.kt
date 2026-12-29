package run.freefall.android

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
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
import android.widget.HorizontalScrollView
import android.widget.ImageView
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
        private val MUTED = Color.parseColor("#6B675F")
        private val ACCENT = Color.parseColor("#AE5130")
        private val ACCENT_SOFT = Color.parseColor("#F4E4DC")
        private val OK_GREEN = Color.parseColor("#27865B")
        private val WARN = Color.parseColor("#9A581F")
        private val CHIP = Color.parseColor("#F1EFE9")
        private val DANGER = Color.parseColor("#A33E32")
        private val DANGER_SOFT = Color.parseColor("#FCEDEA")
        private val DANGER_STROKE = Color.parseColor("#E8C9C3")
        private const val OPENAI_STT = "openai:gpt-4o-mini-transcribe"
        private const val NO_FILE_HISTORY = "No changes yet."

        private val TAB_TITLES = listOf("Chat", "Files", "Settings", "Safety", "Activity")
        private val TAB_ICONS = listOf(
            R.drawable.ic_chat, R.drawable.ic_folder, R.drawable.ic_settings,
            R.drawable.ic_shield, R.drawable.ic_activity,
        )
    }

    private lateinit var prefs: Prefs
    private lateinit var store: PrimusStore
    private lateinit var chatList: LinearLayout
    private lateinit var chatScroll: ScrollView
    private lateinit var setupCard: LinearLayout
    private lateinit var sessionText: TextView
    private lateinit var sessionHint: TextView
    private lateinit var voiceKeyHint: TextView
    private lateinit var taskList: LinearLayout
    private lateinit var skillList: LinearLayout
    private var startRequested = false
    private var pendingSend = false
    private lateinit var fileAccessStatus: TextView
    private lateinit var fileHistoryText: TextView
    private var currentConversationId: String = ""
    private lateinit var urlInput: EditText
    private lateinit var modeGroup: RadioGroup
    private lateinit var modeDesc: TextView
    private lateinit var consentCheck: CheckBox
    private lateinit var speakCheck: CheckBox
    private lateinit var logText: TextView
    private lateinit var stopBtn: TextView
    private lateinit var pttBtn: TextView
    private lateinit var continuousBtn: TextView
    private lateinit var wakeBtn: TextView
    private lateinit var input: EditText
    private lateinit var sendBtn: TextView
    private lateinit var embeddedCheck: CheckBox
    private lateinit var learnSkillsCheck: CheckBox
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
    private val approvalTick = object : Runnable { override fun run() { renderTemporaryApproval() } }
    private lateinit var headerStatus: TextView
    private lateinit var screens: List<View>
    private lateinit var navItems: List<LinearLayout>
    private var selectedTab = 0
    private val permStatus = HashMap<String, TextView>()
    private val permButtons = HashMap<String, TextView>()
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

    /** Pressed-state feedback for the custom flat controls. */
    private fun ripple(radiusDp: Float = 12f): RippleDrawable = RippleDrawable(
        android.content.res.ColorStateList.valueOf(Color.parseColor("#22000000")),
        null,
        rounded(Color.WHITE, radiusDp),
    )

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
            foreground = ripple()
            minHeight = d(48)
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
        renderSessionHint()
        renderTemporaryApproval()
        renderConversation()
        renderSkills()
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
        prefs.learnSkills = learnSkillsCheck.isChecked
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

        // Header: the status pill is visible on every tab and doubles as Start / Pause.
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(18), d(8), d(14), d(8))
        }
        header.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) }, LinearLayout.LayoutParams(d(32), d(32)).apply { marginEnd = d(10) })
        header.addView(textView("Primus", 22f, TEXT, bold = true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerStatus = action("● Offline", CHIP, MUTED, BORDER).apply {
            setOnClickListener { toggleSession() }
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
        root.addView(divider())

        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(CARD)
            setPadding(d(4), d(4), d(4), d(4))
        }
        navItems = TAB_TITLES.mapIndexed { i, title ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = d(56)
                isClickable = true
                isFocusable = true
                contentDescription = "$title tab"
                foreground = ripple()
                addView(ImageView(this@MainActivity).apply { setImageResource(TAB_ICONS[i]) }, LinearLayout.LayoutParams(d(22), d(22)))
                addView(textView(title, 12f, MUTED, bold = true).apply { gravity = Gravity.CENTER })
                setOnClickListener { showTab(i) }
            }
            nav.addView(item, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            item
        }
        root.addView(nav)
        return root
    }

    private fun showTab(index: Int) {
        val i = index.coerceIn(0, screens.size - 1)
        selectedTab = i
        currentFocus?.let {
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(it.windowToken, 0)
        }
        screens.forEachIndexed { n, v -> v.visibility = if (n == i) View.VISIBLE else View.GONE }
        navItems.forEachIndexed { n, item ->
            val color = if (n == i) ACCENT else MUTED
            (item.getChildAt(0) as ImageView).setColorFilter(color)
            (item.getChildAt(1) as TextView).setTextColor(color)
            item.background = if (n == i) rounded(ACCENT_SOFT, 12f) else null
            item.isSelected = n == i
        }
        if (i == 1) refreshFileHistory()
        if (i == 0) updateSetupCard()
    }

    private fun screen(build: LinearLayout.() -> Unit): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(BG)
            isFillViewport = true
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(16), d(4), d(16), d(28))
            build()
        }
        scroll.addView(
            column,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT),
        )
        return scroll
    }

    private fun screenTitle(title: String, detail: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(d(4), d(8), d(4), d(14))
        addView(textView(title, 24f, TEXT, bold = true))
        addView(textView(detail, 14f, MUTED).apply { setPadding(0, d(4), 0, 0) })
    }

    private fun sectionTitle(title: String): TextView =
        textView(title, 16f, TEXT, bold = true).apply { setPadding(0, 0, 0, d(6)) }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(CARD_STROKE)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, d(1))
    }

    private fun fill(topDp: Int = 8): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = d(topDp)
        }

    private fun beside(startDp: Int = 8): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = d(startDp)
        }

    /** A header that shows and hides its content, so rarely used options stay out of the way. */
    private fun LinearLayout.collapsible(title: String, build: LinearLayout.() -> Unit) {
        val body = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            build()
        }
        val toggle = action("$title  ▾", CHIP, TEXT, BORDER)
        toggle.setOnClickListener {
            val open = body.visibility != View.VISIBLE
            body.visibility = if (open) View.VISIBLE else View.GONE
            toggle.text = if (open) "$title  ▴" else "$title  ▾"
        }
        addView(toggle, fill(0))
        addView(body, fill())
    }

    // ------------------------------------------------------------ Chat tab

    private fun screenRun(): View {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG)
        }

        // Conversation toolbar.
        page.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(d(16), 0, d(14), d(6))
            val info = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            sessionText = textView("Not started", 13f, TEXT, bold = true)
            sessionHint = textView("", 12f, MUTED)
            info.addView(sessionText)
            info.addView(sessionHint)
            info.setOnClickListener { showTab(3) }
            addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(action("History", CHIP, TEXT, BORDER).apply { setOnClickListener { showConversationHistory() } }, beside())
            addView(action("+ New", ACCENT_SOFT, ACCENT).apply { setOnClickListener { createNewConversation() } }, beside(6))
        })
        page.addView(divider())

        // Messages take all the free space; the composer stays at the bottom.
        chatScroll = ScrollView(this).apply { isFillViewport = true }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(14), d(10), d(14), d(10))
        }
        setupCard = card { }
        column.addView(setupCard)
        chatList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(chatList)
        chatScroll.addView(column)
        page.addView(chatScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Voice toggles and Stop.
        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(d(12), d(6), d(12), 0)
        }
        continuousBtn = action("Hands-free", CHIP, TEXT, BORDER).apply {
            setOnClickListener {
                withRunningService { if (AgentBus.state.continuous) it.stopContinuous() else it.startContinuous() }
            }
        }
        wakeBtn = action("“Hey Primus”", CHIP, TEXT, BORDER).apply {
            setOnClickListener {
                withRunningService { if (AgentBus.state.wake) it.stopWakeWord() else it.startWakeWord() }
            }
        }
        stopBtn = action("■ Stop task", DANGER_SOFT, DANGER, DANGER_STROKE).apply {
            visibility = View.GONE
            setOnClickListener {
                val stopped = FreefallService.instance?.stopCurrentTask() == true
                toast(if (stopped) "Stopping current task…" else "No active task to stop")
            }
        }
        chips.addView(continuousBtn)
        chips.addView(wakeBtn, beside())
        chips.addView(stopBtn, beside())
        page.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chips)
        })

        // Composer.
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(d(12), d(8), d(12), d(10))
        }
        input = EditText(this).apply {
            hint = "Message Primus…"
            setHintTextColor(MUTED)
            setTextColor(TEXT)
            textSize = 16f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minHeight = d(52)
            maxLines = 5
            background = rounded(FIELD, 26f, BORDER)
            setPadding(d(18), d(14), d(18), d(14))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateComposer()
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        composer.addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        pttBtn = roundButton(R.drawable.ic_mic, "Hold to talk").apply {
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        val svc = FreefallService.instance
                        if (svc != null && AgentBus.state.running) {
                            v.alpha = 0.6f
                            svc.startTalk()
                            toast("Listening… release to send")
                        } else {
                            toggleSession()
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.alpha = 1f
                        if (e.actionMasked == MotionEvent.ACTION_UP) v.performClick()
                        FreefallService.instance?.takeIf { AgentBus.state.running }?.stopTalk()
                        true
                    }
                    else -> false
                }
            }
            setOnClickListener {}
        }
        sendBtn = roundButton(R.drawable.ic_send, "Send message").apply {
            visibility = View.GONE
            setOnClickListener { sendTyped() }
        }
        val size = LinearLayout.LayoutParams(d(52), d(52)).apply { marginStart = d(8) }
        composer.addView(pttBtn, size)
        composer.addView(sendBtn, LinearLayout.LayoutParams(size))
        page.addView(composer)
        return page
    }

    /** A circular accent button with a white icon. */
    private fun roundButton(icon: Int, label: String): TextView = TextView(this).apply {
        background = rounded(ACCENT, 26f)
        foreground = ripple(26f)
        contentDescription = label
        isClickable = true
        isFocusable = true
        val drawable = getDrawable(icon)!!.mutate().apply {
            setTint(Color.WHITE)
            setBounds(0, 0, d(24), d(24))
        }
        setCompoundDrawables(drawable, null, null, null)
        setPadding(d(14), 0, 0, 0)
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun updateComposer() {
        if (!::sendBtn.isInitialized) return
        val typing = input.text.isNotBlank()
        sendBtn.visibility = if (typing) View.VISIBLE else View.GONE
        pttBtn.visibility = if (typing) View.GONE else View.VISIBLE
    }

    private fun withRunningService(block: (FreefallService) -> Unit) {
        val svc = FreefallService.instance
        if (svc == null || !AgentBus.state.running) toggleSession() else block(svc)
    }

    private fun toggleSession() {
        val st = AgentBus.state
        val svc = FreefallService.instance
        when {
            !st.running -> startFlow()
            st.paused -> svc?.resumeAgent()
            else -> svc?.pauseAgent()
        }
    }

    // ------------------------------------------------------------ Files tab

    private fun screenFiles(): View = screen {
        addView(screenTitle("Files", "Primus can only see the one folder you choose."))
        addView(card {
            addView(sectionTitle("Your folder"))
            fileAccessStatus = textView(folderStatusText(), 14f, MUTED)
            addView(fileAccessStatus)
            addView(action("Open folder", ACCENT, Color.WHITE).apply {
                setOnClickListener { showFileManager() }
            }, fill(12))
            addView(action("Choose a different folder", CHIP, TEXT, BORDER).apply {
                setOnClickListener { pickFileFolder() }
            }, fill())
            addView(action("Remove access", DANGER_SOFT, DANGER, DANGER_STROKE).apply {
                setOnClickListener { revokeFolder() }
            }, fill())
        })
        addView(card {
            addView(sectionTitle("Recent changes"))
            fileHistoryText = textView(
                FileOperationJournal.history(this@MainActivity, prefs.fileTreeUri).ifEmpty { listOf(NO_FILE_HISTORY) }.joinToString("\n"),
                13f, MUTED,
            ).apply { setPadding(0, 0, 0, d(10)) }
            addView(fileHistoryText)
            addView(action("Undo last change", CHIP, TEXT, BORDER).apply {
                setOnClickListener { showFileUndo() }
            }, fill(0))
        })
        addView(textView(
            "You can ask in chat too, e.g. “find my biology notes”. Primus asks before changing files. Deleted files may not be recoverable.",
            13f, MUTED,
        ).apply { setPadding(d(4), 0, d(4), 0) })
    }

    private fun folderStatusText(): String =
        if (prefs.fileTreeUri.isBlank()) "No folder chosen yet." else "A folder is connected."

    private fun revokeFolder() {
        val saved = prefs.fileTreeUri
        if (saved.isBlank()) {
            toast("No folder access is saved")
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Remove folder access?")
            .setMessage("Primus will no longer see this folder. Your files are not deleted.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Remove") { _, _ ->
                FreefallService.instance?.cancelPendingFileRequests()
                val savedUri = Uri.parse(saved)
                val grant = contentResolver.persistedUriPermissions.firstOrNull { it.uri == savedUri }
                val flags = (if (grant?.isReadPermission == true) Intent.FLAG_GRANT_READ_URI_PERMISSION else 0) or
                    (if (grant?.isWritePermission == true) Intent.FLAG_GRANT_WRITE_URI_PERMISSION else 0)
                if (flags != 0) runCatching { contentResolver.releasePersistableUriPermission(savedUri, flags) }
                prefs.fileTreeUri = ""
                fileAccessStatus.text = folderStatusText()
                toast("Folder access removed")
            }.show()
    }

    // ------------------------------------------------------------ Settings tab

    private class ModelChoice(val name: String, val prefix: String, val model: String, val keyUrl: String)

    private val modelChoices = listOf(
        ModelChoice("Gemini", "gemini", Prefs.DEFAULT_PROVIDER, "https://aistudio.google.com/apikey"),
        ModelChoice("OpenAI", "openai", "openai:gpt-6-luna", "https://platform.openai.com/api-keys"),
        ModelChoice("OpenRouter", "openrouter", "openrouter:anthropic/claude-haiku-5.5", "https://openrouter.ai/keys"),
        ModelChoice("DeepSeek", "deepseek", "deepseek:deepseek-flash", "https://platform.deepseek.com/api_keys"),
        ModelChoice("MiMo", "mimo", "mimo:mimo-v2.6-flash", ""),
    )

    private fun selectedPrefix(): String = providerInput.text.toString().substringBefore(':').trim().lowercase()

    private fun keyField(prefix: String): EditText? = when (prefix) {
        "gemini" -> geminiInput
        "openai" -> openaiInput
        "openrouter" -> openrouterInput
        "deepseek" -> deepseekInput
        "mimo" -> mimoInput
        else -> null
    }

    private fun screenSettings(): View = screen {
        addView(screenTitle("Settings", "Pick an AI service and paste its key. That is all most people need."))

        providerInput = field(prefs.provider, "gemini:gemini-2.5-flash")
        deciderInput = field(prefs.decider, "local")
        sttInput = field(prefs.stt, "gemini:gemini-2.5-flash, or off")
        geminiInput = field(prefs.geminiKey, "Paste your Gemini key", secret = true)
        openaiInput = field(prefs.openaiKey, "Paste your OpenAI key", secret = true)
        openrouterInput = field(prefs.openrouterKey, "Paste your OpenRouter key", secret = true)
        deepseekInput = field(prefs.deepseekKey, "Paste your DeepSeek key", secret = true)
        mimoInput = field(prefs.mimoKey, "Paste your MiMo key", secret = true)

        val keyBlocks = LinkedHashMap<String, LinearLayout>()
        val chips = LinkedHashMap<String, TextView>()
        fun showProvider(prefix: String) {
            keyBlocks.forEach { (p, block) -> block.visibility = if (p == prefix) View.VISIBLE else View.GONE }
            chips.forEach { (p, chip) ->
                val on = p == prefix
                chip.background = rounded(if (on) ACCENT else CHIP, 24f, if (on) null else BORDER)
                chip.setTextColor(if (on) Color.WHITE else TEXT)
                chip.isSelected = on
            }
        }

        addView(card {
            addView(sectionTitle("AI service"))
            val rows = modelChoices.chunked(3).map { group ->
                val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                addView(row, fill(0))
                row to group
            }
            for (choice in modelChoices) {
                val chip = action(choice.name, CHIP, TEXT, BORDER).apply {
                    setOnClickListener {
                        if (selectedPrefix() != choice.prefix) {
                            providerInput.setText(choice.model)
                            // Move speech-to-text with the service so voice needs only one key.
                            val stt = sttInput.text.toString().trim()
                            if (stt == Prefs.DEFAULT_STT || stt == OPENAI_STT) {
                                if (choice.prefix == "openai") sttInput.setText(OPENAI_STT)
                                if (choice.prefix == "gemini") sttInput.setText(Prefs.DEFAULT_STT)
                            }
                        }
                        showProvider(choice.prefix)
                    }
                }
                chips[choice.prefix] = chip
            }
            rows.forEach { (row, group) ->
                // Equal thirds, padding the last row so button widths match.
                for (i in 0 until 3) {
                    val cell = group.getOrNull(i)?.let { chips[it.prefix] } ?: View(this@MainActivity)
                    if (cell is TextView) cell.setPadding(d(4), d(10), d(4), d(10))
                    // A bare View with WRAP_CONTENT would stretch to the screen height.
                    val height = if (cell is TextView) LinearLayout.LayoutParams.WRAP_CONTENT else 1
                    row.addView(cell, LinearLayout.LayoutParams(0, height, 1f).apply {
                        marginStart = if (i == 0) 0 else d(8)
                        bottomMargin = d(8)
                    })
                }
            }
            for (choice in modelChoices) {
                val block = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(fieldLabel("${choice.name} API key"))
                    addView(keyField(choice.prefix))
                    if (choice.keyUrl.isNotBlank()) {
                        addView(action("Get a ${choice.name} key ↗", CHIP, ACCENT, BORDER).apply {
                            setOnClickListener {
                                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(choice.keyUrl))) }
                                    .onFailure { toast("No browser available") }
                            }
                        }, fill())
                    }
                }
                keyBlocks[choice.prefix] = block
                addView(block)
            }
            voiceKeyHint = textView("", 13f, WARN).apply { setPadding(0, d(8), 0, 0) }
            addView(voiceKeyHint)
            addView(textView("Keys are stored encrypted on this phone. Restart Primus after changing them.", 13f, MUTED).apply {
                setPadding(0, d(8), 0, 0)
            })
        })

        addView(card {
            collapsible("Advanced") {
                addView(fieldLabel("Planner model (provider:model)"))
                addView(providerInput)
                addView(fieldLabel("Safety decision model"))
                addView(deciderInput)
                addView(fieldLabel("Speech-to-text model"))
                addView(sttInput)
                addView(fieldLabel("Extra environment variables, one KEY=VALUE per line"))
                extraEnvInput = field(prefs.extraEnv, "ANTHROPIC_API_KEY=…", multiLine = true)
                addView(extraEnvInput)
                addView(fieldLabel("Maximum planning rounds (0 = default)"))
                maxTurnsInput = field(prefs.maxTurns.toString(), "0").apply { inputType = InputType.TYPE_CLASS_NUMBER }
                addView(maxTurnsInput)
                embeddedCheck = checkBox("Run the brain on this phone", prefs.embeddedBrain)
                addView(embeddedCheck, fill())
                learnSkillsCheck = checkBox("Learn reusable skills from successful tasks", prefs.learnSkills).apply {
                    setOnCheckedChangeListener { _, checked -> prefs.learnSkills = checked }
                }
                addView(learnSkillsCheck, fill())
                addView(textView("When enabled, Primus may save a candidate after a task passes screen verification. Candidates stay disabled until you review and enable them. Applies when the next session starts.", 11f, MUTED))
                addView(fieldLabel("Brain endpoint"))
                urlInput = field(prefs.brainUrl, Prefs.DEFAULT_URL).apply {
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                }
                addView(urlInput)
            }
        })

        providerInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = showProvider(selectedPrefix())
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        showProvider(selectedPrefix())
    }

    private fun checkBox(label: String, checked: Boolean): CheckBox = CheckBox(this).apply {
        text = label
        setTextColor(TEXT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        minHeight = d(48)
        isChecked = checked
        buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
    }

    // ------------------------------------------------------------ Safety tab

    private fun screenSafety(): View = screen {
        addView(screenTitle("Safety", "You decide what Primus is allowed to do."))
        addView(card {
            addView(sectionTitle("How much can Primus do?"))
            modeGroup = RadioGroup(this@MainActivity).apply { orientation = RadioGroup.VERTICAL }
            val items = listOf(
                Mode.DRY_RUN to "Preview: show me the plan, do nothing",
                Mode.BACKGROUND to "Background: open apps, type and scroll",
                Mode.DRIVE to "Drive: also tap and swipe like you would",
                Mode.GUIDE to "Guide: explain and point, never touch",
            )
            for ((mode, label) in items) {
                val rb = RadioButton(this@MainActivity).apply {
                    id = View.generateViewId()
                    text = label
                    tag = mode
                    setTextColor(TEXT)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    minHeight = d(48)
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
                renderSessionHint()
            }
            renderModeDesc(prefs.mode)

            consentCheck = CheckBox(this@MainActivity).apply {
                text = "Allow screen control in Drive mode"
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

            addView(divider())
            addView(textView("Temporary global approval", 14f, TEXT, bold = true).apply { setPadding(0, d(12), 0, d(4)) })
            addView(textView("Approve all assistant action-confirmation requests for a limited time. Android permissions, folder access, screen-capture consent, safety modes and protected-app restrictions still apply. The grant ends when time expires, Primus stops, or the app process restarts.", 12f, MUTED))
            approvalStatusView = textView("", 13f, TEXT, bold = true).apply { setPadding(0, d(10), 0, d(8)) }
            addView(approvalStatusView)
            val approvalRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            for (minutes in listOf(5, 10, 15, 30, 60)) {
                approvalRow.addView(action("${minutes}m", ACCENT_SOFT, ACCENT, BORDER).apply {
                    setOnClickListener { TemporaryApproval.grant(minutes); renderTemporaryApproval(); AgentBus.log("Global action approval granted for $minutes minutes") }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = d(4) })
            }
            addView(approvalRow)
            addView(action("Revoke approval now", DANGER_SOFT, DANGER, DANGER_STROKE).apply {
                setOnClickListener { TemporaryApproval.revoke(); renderTemporaryApproval(); AgentBus.log("Global action approval revoked") }
            }, fill(8))
            renderTemporaryApproval()

            speakCheck = CheckBox(this@MainActivity).apply {
                text = "Read replies aloud"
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
                text = "Floating talk and stop button over other apps"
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
            addView(sectionTitle("Permissions"))
            addView(textView("Start with Microphone and Accessibility. Add others only when you need them.", 13f, MUTED))
            addView(permRow("mic", "Microphone", "Needed to talk to Primus", "Grant") {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            })
            addView(permRow("overlay", "Display over other apps", "Needed to show confirmations over other apps", "Grant") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
            addView(permRow("a11y", "Accessibility service", "Lets Primus read the screen and act. If it is greyed out: App info → ⋮ → Allow restricted settings.", "Open settings") {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            })
            addView(permRow("sms", "SMS", "Only if you want Primus to send texts", "Grant") {
                requestPermissions(arrayOf(Manifest.permission.SEND_SMS), REQ_SMS)
            })
            addView(permRow("writesettings", "Modify system settings", "Only for changing brightness", "Grant") {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")),
                )
            })
            addView(permRow("notif", "Notifications", "Shows status and a Stop button", "Grant") {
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
                "blocked",
                "Protected apps",
                "Selected apps are excluded from screen reading, capture and control. Consider adding banking and password apps.",
                "Settings",
            ) { showBlockedAppsDialog() })
            collapsible("More options") {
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
            }
            addView(textView("Alarms, timers, calls, URLs, navigation, sharing, volume and flashlight do not need extra permissions.", 11f, MUTED).apply {
                setPadding(0, d(8), 0, 0)
            })
        })
    }

    // ------------------------------------------------------------ Log tab

    private fun screenLog(): View = screen {
        addView(screenTitle("Activity", "What Primus has been doing."))
        addView(card {
            addView(sectionTitle("Tasks"))
            taskList = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            addView(taskList)
            addView(action("Stop current task", DANGER_SOFT, DANGER, DANGER_STROKE).apply {
                setOnClickListener {
                    val stopped = FreefallService.instance?.stopCurrentTask() == true
                    toast(if (stopped) "Stop requested" else "No active task to stop")
                }
            }, fill())
        })
        addView(card {
            addView(sectionTitle("Reusable skills"))
            addView(textView("Skill learning must be enabled in Settings. Candidates are disabled until you review and enable them. To use one, say “run [skill name]” in its target app.", 12f, MUTED))
            skillList = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
            addView(skillList)
            addView(action("Refresh skills", ACCENT_SOFT, ACCENT).apply {
                setOnClickListener { renderSkills(); FreefallService.instance?.refreshRoutines() }
            }, fill(8))
        })
        addView(card {
            addView(sectionTitle("Memory"))
            addView(textView("Facts you chose to let Primus remember.", 13f, MUTED))
            addView(action("Manage memories", ACCENT_SOFT, ACCENT).apply {
                setOnClickListener { showMemoryManager() }
            }, fill())
        })
        addView(card {
            collapsible("Technical log") {
                addView(action("Export log", ACCENT_SOFT, ACCENT).apply {
                    setOnClickListener {
                        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TITLE, "primus-log-${System.currentTimeMillis()}.txt")
                        runCatching { startActivityForResult(i, REQ_EXPORT_LOG) }
                    }
                }, fill(0))
                logText = textView("", 11f, MUTED).apply {
                    typeface = Typeface.MONOSPACE
                    setLineSpacing(0f, 1.15f)
                    setTextIsSelectable(true)
                }
                addView(logText, fill())
            }
        })
        renderSkills()
        if (logBuffer.isEmpty()) logBuffer.append("Ready.\n")
        logText.text = logBuffer
    }


    // ------------------------------------------------------------ user-approved file management (Phase 6)

    private fun refreshFileHistory() {
        if (::fileHistoryText.isInitialized) {
            fileHistoryText.text = FileOperationJournal.history(this, prefs.fileTreeUri)
                .ifEmpty { listOf(NO_FILE_HISTORY) }.joinToString("\n")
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
        textView(text, 13f, MUTED).apply { setPadding(0, d(10), 0, d(4)) }

    private fun field(value: String, hint: String, secret: Boolean = false, multiLine: Boolean = false): EditText =
        EditText(this).apply {
            setText(value)
            setHint(hint)
            setHintTextColor(MUTED)
            setTextColor(TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            minHeight = d(48)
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
        col.addView(textView(detail, 13f, MUTED))
        val status = textView("…", 12f, MUTED, bold = true)
        permStatus[key] = status
        col.addView(status)
        val btn = action(btnLabel, CHIP, TEXT, BORDER).apply {
            setOnClickListener { onClick() }
        }
        permButtons[key] = btn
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
        // Nothing left to do once granted, so drop the button.
        permButtons[key]?.visibility = if (ok) View.GONE else View.VISIBLE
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

    private fun micGranted(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun needsApiKey(): Boolean =
        embeddedCheck.isChecked && keyField(selectedPrefix())?.text?.isBlank() == true

    /** The "finish setting up" card on the Chat tab: only what is still missing, one button each. */
    private fun updateSetupCard() {
        if (!::setupCard.isInitialized) return
        voiceKeyHint.text = if (sttInput.text.toString().startsWith("openai:") && openaiInput.text.isBlank()) {
            "Voice input is set to OpenAI, so it needs an OpenAI key (or change speech-to-text under Advanced)."
        } else if (sttInput.text.toString().startsWith("gemini:") && geminiInput.text.isBlank()) {
            "Voice input uses Gemini, so it needs a Gemini key (or change speech-to-text under Advanced)."
        } else ""
        voiceKeyHint.visibility = if (voiceKeyHint.text.isEmpty()) View.GONE else View.VISIBLE

        val steps = ArrayList<Pair<String, () -> Unit>>()
        if (needsApiKey()) steps += Pair("Add an AI key") { showTab(2) }
        if (!Settings.canDrawOverlays(this)) {
            steps += Pair("Allow display over other apps") { showTab(3) }
        }
        if (!micGranted()) steps += Pair("Allow the microphone") {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
        if (!(FreefallAccessibilityService.isReady() || accessibilityEnabled())) {
            steps += Pair("Turn on Accessibility") { showTab(3) }
        }
        setupCard.removeAllViews()
        setupCard.visibility = if (steps.isEmpty()) View.GONE else View.VISIBLE
        if (steps.isEmpty()) return
        setupCard.addView(sectionTitle("Finish setting up (${steps.size} left)"))
        steps.forEach { (title, fix) ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, d(2), 0, d(2))
            }
            row.addView(textView(title, 14f, TEXT), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(action("Fix", ACCENT_SOFT, ACCENT).apply {
                contentDescription = "Fix: $title"
                setOnClickListener { fix() }
            }, beside())
            setupCard.addView(row)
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
                            s.text = if (alive) "Shizuku running (not granted)" else "Not detected · optional"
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
        if (requestCode == REQ_MIC && startRequested) {
            // Carry on with the Start the user already asked for.
            startRequested = false
            if (granted) startFlow() else pendingSend = false
        }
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
        if (needsApiKey()) {
            pendingSend = false
            toast("Add your AI key first")
            showTab(2)
            return
        }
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
        if (mode == Mode.DRIVE && !consentCheck.isChecked) {
            pendingSend = false
            toast("Allow screen control, or pick another mode")
            showTab(3)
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
        // Ask once. Ask again only if screen content would go to a different AI service or brain.
        val destination = prefs.provider + "|" + prefs.brainUrl
        val consentStore = getSharedPreferences("screen_disclosure", MODE_PRIVATE)
        if (consentStore.getString("accepted_for", null) == destination) {
            onContinue()
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Allow Primus to inspect your screen?")
            .setMessage(
                "While a Primus session is running, screen frames are captured so the assistant can understand the app and the task. Frames are sent to the brain/model configured in Settings; depending on that provider, screen content may leave this device. You can stop the session at any time.\n\n" +
                    "Screen inspection does not grant permission to tap, type or control apps. Computer interaction is governed separately by the Safety mode and Drive consent. Sensitive apps on your blocklist remain excluded."
            )
            .setNegativeButton("Cancel") { _, _ -> pendingSend = false }
            .setOnCancelListener { pendingSend = false }
            .setPositiveButton("Continue") { _, _ ->
                consentStore.edit().putString("accepted_for", destination).apply()
                onContinue()
            }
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
            pendingSend = false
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
        if (svc == null || !AgentBus.state.running || AgentBus.state.session == null) {
            // Start on demand; the message stays in the box and goes out once connected.
            pendingSend = true
            if (!AgentBus.state.running) startFlow() else toast("Connecting…")
            return
        }
        pendingSend = false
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
        if (!::chatList.isInitialized) return
        chatList.removeAllViews()
        val messages = store.messagesFor(currentConversationId)
        if (messages.isEmpty()) {
            renderEmptyChat()
            return
        }
        messages.takeLast(80).forEach { message ->
            val mine = message.role == MessageRole.USER
            val bubble = textView(message.content, 15f, if (mine) Color.WHITE else TEXT).apply {
                background = rounded(if (mine) ACCENT else CARD, 18f, if (mine) null else CARD_STROKE)
                setPadding(d(14), d(10), d(14), d(10))
                setTextIsSelectable(true)
                maxWidth = (resources.displayMetrics.widthPixels * 0.82f).toInt()
                setLineSpacing(d(2).toFloat(), 1.05f)
            }
            chatList.addView(bubble, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = if (mine) Gravity.END else Gravity.START
                bottomMargin = d(8)
            })
        }
        chatScroll.post { chatScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun renderEmptyChat() {
        chatList.addView(textView("What can I help with?", 24f, TEXT, bold = true).apply { setPadding(d(4), d(8), 0, d(4)) })
        chatList.addView(textView("Type below, hold the mic, or try one of these.", 14f, MUTED).apply { setPadding(d(4), 0, 0, d(8)) })
        listOf(
            "Set a timer" to "Set a timer for 25 minutes.",
            "Explain a topic" to "Explain this topic to me in simple terms: ",
            "Read my screen" to "Look at my current screen and explain what is happening.",
            "Plan my day" to "Help me organise my day.",
        ).chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { i, (label, prompt) ->
                row.addView(action(label, CARD, TEXT, CARD_STROKE).apply {
                    setOnClickListener {
                        input.setText(prompt)
                        input.setSelection(input.text.length)
                        input.requestFocus()
                        getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(input, 0)
                    }
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = if (i == 0) 0 else d(8)
                })
            }
            chatList.addView(row, fill())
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
                val lifecycle = store.taskLifecycleState(task.id)
                val lifecycleTimeline = store.taskLifecycleEvents(task.id).joinToString("\n") {
                    it.fromState.name.lowercase().replace('_', ' ') + " → " +
                        it.toState.name.lowercase().replace('_', ' ') + " · " +
                        formatter.format(java.util.Date(it.createdAtEpochMs))
                }
                val details = buildString {
                    append("Task status: ").append(task.status.name.lowercase().replace('_', ' '))
                    lifecycle?.let { append("\nAgent lifecycle: ").append(it.name.lowercase().replace('_', ' ')) }
                    task.resultSummary?.takeIf { it.isNotBlank() }?.let { append("\n\n").append(it) }
                    if (progress.isNotBlank()) append("\n\nProgress and actions\n").append(progress)
                    if (timeline.isNotBlank()) append("\n\nStatus history\n").append(timeline)
                    if (lifecycleTimeline.isNotBlank()) append("\n\nAgent lifecycle\n").append(lifecycleTimeline)
                }
                val active = task.status in setOf(
                    run.freefall.android.foundation.domain.TaskStatus.RUNNING,
                    run.freefall.android.foundation.domain.TaskStatus.QUEUED,
                    run.freefall.android.foundation.domain.TaskStatus.WAITING_FOR_APPROVAL,
                )
                android.app.AlertDialog.Builder(this)
                    .setTitle(task.goal)
                    .setMessage(details.ifBlank { "No execution details recorded yet." })
                    .setNeutralButton(if (active) "Task controls" else null) { _, _ -> showTaskControls(task.id) }
                    .setPositiveButton("Close", null)
                    .show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun renderSkills() {
        if (!::skillList.isInitialized || !::store.isInitialized) return
        skillList.removeAllViews()
        val skills = store.skills()
        if (skills.isEmpty()) {
            skillList.addView(textView("No saved skills yet. Complete a supported workflow and review its candidate here.", 13f, MUTED))
            return
        }
        skills.forEach { skill ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, d(10), 0, d(10))
            }
            row.addView(textView(skill.name, 14f, TEXT, bold = true))
            row.addView(textView("${skill.target} · ${if (skill.enabled) "Enabled" else "Disabled — review required"}", 12f, if (skill.enabled) OK_GREEN else WARN))
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(action("Review", CHIP, TEXT, BORDER).apply {
                setOnClickListener { showSkillDetails(skill.id) }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = d(6) })
            actions.addView(action(if (skill.enabled) "Disable" else "Review & enable", if (skill.enabled) DANGER_SOFT else ACCENT_SOFT, if (skill.enabled) DANGER else ACCENT).apply {
                setOnClickListener {
                    if (skill.enabled) {
                        store.setSkillEnabled(skill.id, false)
                        FreefallService.instance?.refreshRoutines()
                        renderSkills()
                    } else {
                        showSkillDetails(skill.id)
                    }
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = d(6) })
            actions.addView(action("Delete", DANGER_SOFT, DANGER, DANGER_STROKE).apply {
                setOnClickListener {
                    android.app.AlertDialog.Builder(this@MainActivity)
                        .setTitle("Delete saved skill?")
                        .setMessage("This removes the reusable workflow from this device. It does not affect task history.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Delete") { _, _ ->
                            store.deleteSkill(skill.id)
                            FreefallService.instance?.refreshRoutines()
                            renderSkills()
                        }.show()
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(actions)
            skillList.addView(row)
            skillList.addView(divider())
        }
    }

    private fun showSkillDetails(id: String) {
        val skill = store.skills().firstOrNull { it.id == id } ?: return
        val steps = runCatching { org.json.JSONObject(skill.planJson).getJSONArray("steps") }.getOrNull()
        val stepText = if (steps == null) "No readable steps." else buildString {
            for (i in 0 until steps.length()) {
                val step = steps.optJSONObject(i) ?: continue
                append(i + 1).append(". ").append(step.optString("action"))
                step.optString("role").takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                step.optString("label").takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                append("\n")
            }
        }
        val details = "Original goal: ${skill.request}\nTarget app: ${skill.target}\n\nRecorded semantic steps:\n$stepText\nThis skill is only a shortcut candidate. Primus re-resolves each target on the current screen and runs every action through the normal safety and approval checks."
        android.app.AlertDialog.Builder(this)
            .setTitle(skill.name)
            .setMessage(details)
            .setPositiveButton(if (skill.enabled) "Disable" else "Enable") { _, _ ->
                store.setSkillEnabled(skill.id, !skill.enabled)
                FreefallService.instance?.refreshRoutines()
                renderSkills()
            }
            .setNeutralButton("Rename") { _, _ ->
                val field = EditText(this).apply { setText(skill.name); inputType = InputType.TYPE_CLASS_TEXT }
                android.app.AlertDialog.Builder(this)
                    .setTitle("Rename skill")
                    .setView(field)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Save") { _, _ ->
                        store.updateSkillName(skill.id, field.text.toString())
                        FreefallService.instance?.refreshRoutines()
                        renderSkills()
                    }.show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showTaskControls(taskId: String) {
        val task = store.getTask(taskId) ?: return
        val state = store.taskLifecycleState(taskId)
        val options = when (state) {
            run.freefall.android.foundation.domain.TaskLifecycleState.PAUSED ->
                arrayOf("Resume after fresh screen observation", "Cancel task")
            run.freefall.android.foundation.domain.TaskLifecycleState.RUNNING,
            run.freefall.android.foundation.domain.TaskLifecycleState.QUEUED,
            run.freefall.android.foundation.domain.TaskLifecycleState.PLANNING,
            run.freefall.android.foundation.domain.TaskLifecycleState.WAITING_FOR_APPROVAL ->
                arrayOf("Pause task", "Cancel task")
            else -> arrayOf("Close")
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Task controls")
            .setItems(options) { _, which ->
                when (options[which]) {
                    "Pause task" -> {
                        if (FreefallService.instance?.pauseCurrentTask() != true) toast("No active task could be paused.")
                    }
                    "Resume after fresh screen observation" -> {
                        if (FreefallService.instance?.resumeCurrentTask() != true) toast("Waiting for a fresh screen observation before resuming.")
                    }
                    "Cancel task" -> {
                        android.app.AlertDialog.Builder(this)
                            .setTitle("Cancel task?")
                            .setMessage("This stops the current task, not the Primus session.")
                            .setNegativeButton("Keep running", null)
                            .setPositiveButton("Cancel task") { _, _ ->
                                if (FreefallService.instance?.stopCurrentTask() != true) toast("No active task could be cancelled.")
                                renderTaskHistory()
                            }.show()
                    }
                }
                renderTaskHistory()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun renderTaskHistory() {
        if (!::taskList.isInitialized) return
        val tasks = store.tasks()
        taskList.removeAllViews()
        if (tasks.isEmpty()) {
            taskList.addView(textView("Nothing yet. Tasks you give Primus show up here.", 13f, MUTED))
            return
        }
        tasks.take(20).forEach { task ->
            val status = task.status.name.lowercase().replace('_', ' ')
            taskList.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(d(4), d(10), d(4), d(10))
                isClickable = true
                isFocusable = true
                foreground = ripple()
                addView(textView(task.goal, 14f, TEXT, bold = true))
                val lifecycle = store.taskLifecycleState(task.id)
                addView(textView(
                    "$status" + (lifecycle?.let { " · " + it.name.lowercase().replace('_', ' ') } ?: "") + "  ·  tap for details",
                    13f, MUTED,
                ))
                if (task.status in setOf(
                    run.freefall.android.foundation.domain.TaskStatus.RUNNING,
                    run.freefall.android.foundation.domain.TaskStatus.QUEUED,
                    run.freefall.android.foundation.domain.TaskStatus.WAITING_FOR_APPROVAL,
                )) {
                    val controls = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
                    val paused = lifecycle == run.freefall.android.foundation.domain.TaskLifecycleState.PAUSED
                    controls.addView(action(if (paused) "Resume" else "Pause", CHIP, TEXT, BORDER).apply {
                        setOnClickListener {
                            val service = FreefallService.instance
                            val ok = if (paused) service?.resumeCurrentTask() == true else service?.pauseCurrentTask() == true
                            if (!ok) toast(if (paused) "A fresh screen observation is required before resuming." else "No active task can be paused.")
                            renderTaskHistory()
                        }
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = d(8) })
                    controls.addView(action("Cancel", DANGER_SOFT, DANGER, DANGER_STROKE).apply {
                        setOnClickListener {
                            android.app.AlertDialog.Builder(this@MainActivity)
                                .setTitle("Cancel this task?")
                                .setMessage("Primus will stop this task but keep the assistant session running.")
                                .setNegativeButton("Keep running", null)
                                .setPositiveButton("Cancel task") { _, _ ->
                                    if (FreefallService.instance?.stopCurrentTask() != true) toast("No active task could be cancelled.")
                                    renderTaskHistory()
                                }.show()
                        }
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(controls)
                }
                setOnClickListener { showTaskHistory() }
            })
            taskList.addView(divider())
        }
    }

    private fun renderTemporaryApproval() {
        val view = approvalStatusView ?: return
        val remaining = TemporaryApproval.remainingMs()
        view.text = if (remaining > 0L) {
            val seconds = (remaining / 1000L).toInt()
            "Global approval active · %02d:%02d remaining".format(java.util.Locale.US, seconds / 60, seconds % 60)
        } else "Global approval inactive · individual confirmation required"
        view.removeCallbacks(approvalTick)
        if (remaining > 0L) view.postDelayed(approvalTick, 1000L)
    }

    private fun renderSessionHint() {
        if (!::sessionHint.isInitialized) return
        sessionHint.text = when (prefs.mode) {
            Mode.DRY_RUN -> "Preview mode: won't touch your phone ›"
            Mode.BACKGROUND -> "Background mode ›"
            Mode.DRIVE -> "Drive mode ›"
            Mode.GUIDE -> "Guide mode ›"
        }
    }

    // ------------------------------------------------------------ AgentBus

    override fun onState(state: AgentBus.State) {
        val waiting = state.paused || state.label == "Waiting for you"
        headerStatus.text = when {
            !state.running -> "▶ Start"
            state.paused -> "▶ Resume"
            else -> "❚❚ Pause"
        }
        headerStatus.setTextColor(if (!state.running || state.paused) Color.WHITE else TEXT)
        headerStatus.background = rounded(
            if (!state.running || state.paused) ACCENT else CHIP, 24f,
            if (!state.running || state.paused) null else BORDER,
        )
        sessionText.text = when {
            !state.running -> state.error?.takeIf { it.isNotBlank() }?.let { "⚠ $it" } ?: "Not started"
            state.error?.isNotBlank() == true -> "⚠ ${state.error}"
            state.session == null -> "Connecting…"
            state.paused -> "Paused"
            else -> "● " + (if (state.label == "Idle") "Ready" else state.label) +
                (state.detail?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
        }
        sessionText.setTextColor(
            when {
                state.error?.isNotBlank() == true -> WARN
                !state.running -> TEXT
                waiting -> WARN
                else -> OK_GREEN
            },
        )
        renderSessionHint()
        stopBtn.visibility = if (state.running) View.VISIBLE else View.GONE
        styleToggle(continuousBtn, state.continuous, "Hands-free")
        styleToggle(wakeBtn, state.wake, "“Hey Primus”")
        if (pendingSend && state.running && state.session != null) {
            pendingSend = false
            input.post { sendTyped() }
        }
    }

    private fun styleToggle(button: TextView, on: Boolean, label: String) {
        button.text = if (on) "✓ $label" else label
        button.setTextColor(if (on) ACCENT else TEXT)
        button.background = rounded(if (on) ACCENT_SOFT else CHIP, 24f, if (on) ACCENT else BORDER)
        button.isSelected = on
    }

    override fun onLog(line: String) {
        logBuffer.append(line).append('\n')
        if (logBuffer.length > 9000) logBuffer.delete(0, logBuffer.length - 6500)
        logText.text = logBuffer
        if (line.contains("Said: ") || line == "Voice transcript saved to conversation") renderConversation()
        if (line.contains("Task ") || line.contains("Stop requested for task")) renderTaskHistory()
        if (line.contains("reusable skill")) renderSkills()
    }
}
