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
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import rikka.shizuku.Shizuku
import run.freefall.android.core.Mode

/**
 * Primus (the Android port of Primus): the app is split into four tabs — Run (status,
 * start/stop, push-to-talk and typed input), Settings (brain, models, keys),
 * Safety (mode, consent, permissions) and Log. The agent itself runs in
 * [FreefallService] as a foreground service.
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
        private const val REQ_SHIZUKU = 3001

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

        private val TAB_TITLES = listOf("Chat", "Settings", "Safety", "Activity")
        private val TAB_SUBS = listOf(
            "Chat · 语音与实时操作",
            "Settings · Brain、模型与 Key",
            "Safety · Safety mode与系统Grant",
            "Activity · 实时输出",
        )
    }

    private lateinit var prefs: Prefs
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
    private lateinit var confirmCheck: CheckBox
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
        AgentBus.init(this)
        PrivilegedShell.init(applicationContext)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        setContentView(buildUi())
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
        prefs.confirmations = confirmCheck.isChecked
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
        headerStatus = textView("未Chat", 12f, MUTED, bold = true).apply {
            background = rounded(Color.parseColor("#171C29"), 20f, BORDER)
            setPadding(d(12), d(6), d(12), d(6))
        }
        header.addView(headerStatus)
        root.addView(header)

        val content = FrameLayout(this)
        screens = listOf(screenRun(), screenSettings(), screenSafety(), screenLog())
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
            setBackgroundColor(Color.parseColor("#0E1119"))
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

    // ------------------------------------------------------------ Run tab

    private fun screenRun(): View = screen {
        // Chat-first layout inspired by the Primus Windows client.
        addView(card {
            addView(textView("Your assistant, ready when you are", 22f, TEXT, bold = true))
            addView(textView(
                "Ask a question, describe a task, or talk to Primus. Your conversations stay on this device.",
                13f, MUTED,
            ).apply { setPadding(0, d(5), 0, d(2)) })
        })

        addView(card {
            val statusRow = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            statusText = textView("Offline", 16f, MUTED, bold = true)
            statusRow.addView(statusText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            headerStatus = textView("OFFLINE", 10f, MUTED, bold = true).apply {
                background = rounded(Color.parseColor("#F1EFE9"), 18f, BORDER)
                setPadding(d(10), d(5), d(10), d(5))
            }
            statusRow.addView(headerStatus)
            addView(statusRow)
            infoText = textView("Start Primus to begin a conversation.", 12f, MUTED).apply {
                setPadding(0, d(5), 0, d(10))
            }
            addView(infoText)
            val controls = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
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
            controls.addView(startBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            controls.addView(stopBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = d(8)
            })
            addView(controls)
        })

        addView(card {
            addView(textView("Message Primus", 13f, MUTED, bold = true))
            input = EditText(this@MainActivity).apply {
                hint = "Tell Primus what you need…"
                setHintTextColor(MUTED)
                setTextColor(TEXT)
                textSize = 15f
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                minLines = 3
                maxLines = 6
                background = rounded(FIELD, 14f, BORDER)
                setPadding(d(14), d(12), d(14), d(12))
            }
            addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = d(8)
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
                            if (svc != null && AgentBus.state.running) svc.startTalk() else AgentBus.log("Start Primus first.")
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
            actions.addView(pttBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            sendBtn = action("Send  ↑", ACCENT, Color.WHITE).apply {
                setOnClickListener { sendTyped() }
            }
            actions.addView(sendBtn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = d(8)
            })
            addView(actions)
            addView(textView("Screen understanding and computer actions remain subject to Android permissions and the selected safety mode.", 11f, MUTED).apply {
                setPadding(0, d(8), 0, 0)
            })
        })

        addView(card {
            addView(textView("Voice controls", 13f, MUTED, bold = true))
            continuousBtn = action("Continuous conversation: Off", Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
                setOnClickListener {
                    val svc = FreefallService.instance
                    if (svc == null || !AgentBus.state.running) {
                        AgentBus.log("Start Primus first.")
                        return@setOnClickListener
                    }
                    if (AgentBus.state.continuous) svc.stopContinuous() else svc.startContinuous()
                }
            }
            addView(continuousBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = d(8)
            })
            wakeBtn = action("Wake word: Off · “Hey Primus”", Color.parseColor("#F1EFE9"), TEXT, BORDER).apply {
                setOnClickListener {
                    val svc = FreefallService.instance
                    if (svc == null || !AgentBus.state.running) {
                        AgentBus.log("Start Primus first.")
                        return@setOnClickListener
                    }
                    if (AgentBus.state.wake) svc.stopWakeWord() else svc.startWakeWord()
                }
            }
            addView(wakeBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(textView(
                "Hold to talk for one request, or enable continuous conversation for hands-free use. Wake-word detection runs on-device after its model is downloaded.",
                11f, MUTED,
            ).apply { setPadding(0, d(8), 0, 0) })
        })

        addView(card {
            addView(textView("Quick setup", 13f, MUTED, bold = true))
            setupHint = textView("Checking permissions…", 12f, WARN).apply { setPadding(0, d(5), 0, d(8)) }
            addView(setupHint)
            addView(action("Review permissions", ACCENT_SOFT, ACCENT, BORDER).apply {
                setOnClickListener { showTab(2) }
            })
        })
    }

    // ------------------------------------------------------------ Settings tab

    private fun screenSettings(): View = screen {
        addView(card {
            addView(textView("Brain endpoint", 12f, MUTED, bold = true))
            addView(textView("内置 brain Chat时保持默认 ws://127.0.0.1:8765/v1/session；关闭内置 brain 后可填电脑地址 ws://电脑IP:8765/v1/session，或用 adb reverse tcp:8765 tcp:8765", 11f, MUTED).apply {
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
            addView(textView("启动后再修改地址或模式，需要停止并重新Start。", 11f, MUTED).apply {
                setPadding(0, d(6), 0, 0)
            })
        })

        addView(card {
            addView(textView("Embedded brain", 12f, MUTED, bold = true))
            addView(textView("在本机Chat原版 freefall serve（Python 3.13 + websockets/httpx/Pillow）。需要模型 API Key 和联网；地址须是本机回环。", 11f, MUTED).apply {
                setPadding(0, d(2), 0, d(6))
            })
            embeddedCheck = CheckBox(this@MainActivity).apply {
                text = "在手机内Chat brain（无需电脑）"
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
            addView(textView("Key 使用 Android Keystore AES-GCM 加密Save（旧的明文 Key 会自动迁移）。轮数修改需重新Start服务生效。关闭内置 brain 时以上配置不生效。", 11f, MUTED).apply {
                setPadding(0, d(6), 0, 0)
            })
        })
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

            confirmCheck = CheckBox(this@MainActivity).apply {
                text = "执行前需要我确认（关闭后高风险操作自动执行；退出/关闭快捷键仍确认，需重新Start生效）"
                setTextColor(TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                isChecked = prefs.confirmations
                buttonTintList = android.content.res.ColorStateList.valueOf(ACCENT)
                setOnCheckedChangeListener { _, checked -> prefs.confirmations = checked }
            }
            addView(confirmCheck)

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
                text = "显示桌面悬浮胶囊（Status/按住说/停止按钮；默认关闭，不用它也能语音唤醒和音量下键×2急停）"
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
            addView(textView("Safety清单（对应 macOS 版的辅助功能 / 录屏 / MicrophoneGrant）", 12f, MUTED, bold = true).apply {
                setPadding(0, 0, 0, d(6))
            })
            addView(permRow("mic", "Microphone", "Hold to talk（24 kHz PCM16）必选", "Grant") {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            })
            addView(permRow("overlay", "Display over other apps", "Voice bubble, confirmations and visual annotations", "Grant") {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            })
            addView(permRow("a11y", "Accessibility service", "读取界面、截图(Android 11+)、点击输入、音量下键×2Pause；Android 13+ 侧载需先在应用信息 ⋮ 允许受限Settings", "Open settings") {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            })
            addView(permRow("sms", "SMS", "sms 原生命令：SendSMS", "Grant") {
                requestPermissions(arrayOf(Manifest.permission.SEND_SMS), REQ_SMS)
            })
            addView(permRow("writesettings", "修改系统Settings", "Required for native brightness control", "Grant") {
                startActivity(
                    Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName")),
                )
            })
            addView(permRow("notif", "Notifications", "前台服务Notifications（Android 13+ 可选）", "Grant") {
                if (Build.VERSION.SDK_INT >= 33) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
                } else {
                    startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
                }
            })
            addView(permRow(
                "battery",
                "Background operation",
                "允许应用后台持续Chat；荣耀/华为还需在「应用启动管理」中设为手动管理并允许自启动、关联启动、后台活动",
                "去Settings",
            ) {
                val pm = getSystemService(PowerManager::class.java)
                if (pm?.isIgnoringBatteryOptimizations(packageName) == true) {
                    toast("Battery optimization is disabled")
                    AgentBus.log("后台保活：Battery optimization is disabled")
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
                "去Settings",
            ) { openStartupSettings() })
            addView(permRow(
                "tile",
                "快捷Settings磁贴",
                "在Notifications栏快捷开关里一键 Pause/Resume 语音唤醒或连续对话，无需打开应用",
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
                    toast("请在快捷Settings中确认Add「Primus Voice」")
                } else {
                    runCatching { startActivity(Intent("android.settings.QUICK_SETTINGS_TILES")) }
                    toast("请手动Add「Primus Voice」磁贴")
                }
            })
            addView(permRow(
                "blocked",
                "Protected apps",
                "选中的应用禁止读屏/截图和操作：前台命中时PauseSend屏幕并拒绝命令（银行、密码类 App 建议加入）",
                "Settings",
            ) { showBlockedAppsDialog() })
            addView(permRow(
                "priv",
                "Root / Shizuku · optional",
                "有 Root 或Chat Shizuku 并Grant时，用 shell 的 uiautomator / input 作为输入与手势兜底",
                "检测/Grant",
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
                                    AgentBus.log("高级输入：Shizuku · UserService=${if (ok) "已连接" else "Not connected"}")
                                } else {
                                    val idOut = PrivilegedShell.exec("id")?.trim()?.take(120)
                                    AgentBus.log("高级输入：Root · exec(id)=${idOut ?: "失败"}")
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
            addView(textView("闹钟、计时器、拨号、网址、导航、分享、音量、手电筒不需要额外Safety。", 11f, MUTED).apply {
                setPadding(0, d(8), 0, 0)
            })
        })
    }

    // ------------------------------------------------------------ Log tab

    private fun screenLog(): View = screen {
        addView(card {
            addView(textView("Activity", 12f, MUTED, bold = true).apply { setPadding(0, 0, 0, d(6)) })
            val exportBtn = action("导出Activity", ACCENT_SOFT, Color.WHITE, ACCENT).apply {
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
            logText = textView("", 11f, Color.parseColor("#A9B4C6")).apply {
                typeface = Typeface.MONOSPACE
                setLineSpacing(0f, 1.15f)
                setTextIsSelectable(true)
            }
            addView(logText)
        })
        if (logBuffer.isEmpty()) logBuffer.append("就绪。Grant后点击「Start」，brain Chat在电脑上。\n")
        logText.text = logBuffer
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
            Mode.BACKGROUND -> "background：只通过Accessibility service操作（按节点点击、插入文字、滚动、打开应用），不注入指针手势。需要开启Accessibility service。"
            Mode.DRIVE -> "drive：允许代理用Accessibility手势真实点击、长按、滑动和输入。必须勾选下方同意，且需开启Accessibility service。"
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
        val btn = action(btnLabel, Color.parseColor("#222838"), TEXT, BORDER).apply {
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
                s.text = "✓ 已Grant"
                s.setTextColor(OK_GREEN)
            }
            optionalMissing -> {
                s.text = "Not enabled · optional"
                s.setTextColor(MUTED)
            }
            else -> {
                s.text = "未Grant"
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
            setupHint.text = "✓ 基础Safety、Accessibility、后台保活与高级输入已就绪"
            setupHint.setTextColor(OK_GREEN)
        } else {
            setupHint.text = "待完成/可选 ${missing.size} 项：${missing.joinToString("、")}"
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
        AgentBus.log("后台保活：已打开自启动/应用管理Settings")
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
            s.text = "按系统Settings（荣耀/华为建议手动允许）"
            s.setTextColor(MUTED)
        }
        permStatus["blocked"]?.let { s ->
            val n = prefs.blockedApps.size
            s.text = if (n == 0) "未Settings" else "$n apps protected"
            s.setTextColor(if (n == 0) MUTED else OK_GREEN)
        }
        permStatus["tile"]?.let { s ->
            s.text = "可在Notifications栏快捷开关中Add"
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
                            s.text = if (alive) "Shizuku Chat中（未Grant）" else "Not detected · optional"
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
            AgentBus.log(if (granted) "已授予MicrophoneSafety" else "MicrophoneSafety未授予：Hold to talk不可用")
        } else if (requestCode == REQ_SMS) {
            AgentBus.log(if (granted) "已授予SMSSafety" else "SMSSafety未授予：sms 命令不可用")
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
            toast("Brain endpoint需以 ws:// 或 wss:// 开头")
            return
        }
        prefs.brainUrl = url
        val mode = selectedMode()
        prefs.mode = mode
        prefs.driveConsent = consentCheck.isChecked
        prefs.speakReplies = speakCheck.isChecked
        saveBrainSettings()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast("请先授予MicrophoneSafety")
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        if (mode == Mode.DRIVE && !consentCheck.isChecked) {
            toast("Drive mode requires explicit consent")
            return
        }
        if ((mode == Mode.BACKGROUND || mode == Mode.DRIVE) && !(FreefallAccessibilityService.isReady() || accessibilityEnabled())) {
            AgentBus.log("提示：Accessibility service未开启，点击/输入/滚动类指令会被拒绝（no_target_app）")
        }
        if (mode == Mode.DRIVE && !Settings.canDrawOverlays(this)) {
            AgentBus.log("提示：Display over other apps未Grant，将不Send确认请求（风险操作会按拒绝处理），也不显示绘图")
        }
        val a11yCapture = FreefallAccessibilityService.isReady()
        val shizukuCapture = !a11yCapture && PrivilegedShell.mode() == PrivilegedShell.Mode.SHIZUKU &&
            PrivilegedShell.waitForShizukuService(1500)
        if (a11yCapture || shizukuCapture) {
            AgentBus.log(if (a11yCapture) "使用Accessibility截图（Android 11+），跳过录屏Grant" else "使用 Shizuku UiAutomation 截图，跳过录屏Grant")
            val i = Intent(this, FreefallService::class.java)
                .setAction(FreefallService.ACTION_START)
                .putExtra(FreefallService.EXTRA_URL, prefs.brainUrl)
                .putExtra(FreefallService.EXTRA_MODE, prefs.mode.wire)
                .putExtra(FreefallService.EXTRA_CONSENT, prefs.driveConsent)
                .putExtra(FreefallService.EXTRA_SPEAK, prefs.speakReplies)
            startForegroundService(i)
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_CAPTURE)
    }

    @Deprecated("Activity result API not used to keep the project free of AndroidX")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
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
                        toast(if (ok) "Activity已导出" else "Activity导出失败")
                        AgentBus.log(if (ok) "Activity已导出" else "Activity导出失败")
                    }
                }.apply { isDaemon = true; start() }
            }
            return
        }
        if (requestCode != REQ_CAPTURE) return
        if (resultCode != RESULT_OK || data == null) {
            AgentBus.log("已Cancel录屏Grant")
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
            toast("请先点击「Start」")
            return
        }
        svc.sendText(t)
        input.setText("")
    }

    // ------------------------------------------------------------ AgentBus

    override fun onState(state: AgentBus.State) {
        headerStatus.text = if (state.running) "Chat中" else "未Chat"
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
            "未Chat"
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
            if (state.running && !state.paused) Color.parseColor("#2A3245") else ACCENT,
            12f,
            if (state.running && !state.paused) BORDER else null,
        )
        startBtn.alpha = 1f
        stopBtn.alpha = if (state.running) 1f else 0.45f
        stopBtn.isEnabled = state.running
        pttBtn.alpha = if (state.running) 1f else 0.55f
        continuousBtn.alpha = if (state.running) 1f else 0.55f
        continuousBtn.isEnabled = state.running
        continuousBtn.text = if (state.continuous) "Continuous conversation: On · tap to turn off" else "Continuous conversation: Off（自动检测说话并Send）"
        continuousBtn.setTextColor(if (state.continuous) Color.WHITE else TEXT)
        continuousBtn.background = rounded(if (state.continuous) ACCENT_SOFT else Color.parseColor("#1B2436"), 12f, if (state.continuous) ACCENT else BORDER)
        wakeBtn.alpha = if (state.running) 1f else 0.55f
        wakeBtn.isEnabled = state.running
        wakeBtn.text = if (state.wake) "Wake word: On · say “Hey Primus”" else "Wake word: Off · say “Hey Primus” to wake"
        wakeBtn.setTextColor(if (state.wake) Color.WHITE else TEXT)
        wakeBtn.background = rounded(if (state.wake) ACCENT_SOFT else Color.parseColor("#1B2436"), 12f, if (state.wake) ACCENT else BORDER)
        input.isEnabled = state.running
        sendBtn.alpha = if (state.running) 1f else 0.45f
    }

    override fun onLog(line: String) {
        logBuffer.append(line).append('\n')
        if (logBuffer.length > 9000) logBuffer.delete(0, logBuffer.length - 6500)
        logText.text = logBuffer
    }
}
