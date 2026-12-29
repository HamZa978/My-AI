package krd.kurdishai

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The quick assistant sheet: opens over whatever app is on screen (floating button, Quick Settings tile,
 * the phone's assistant gesture), listens at once, and hands the request to the assistant.
 * Questions are answered in the sheet; phone tasks close it so the assistant can work in the apps below.
 */
class AssistActivity : Activity(), Agent.Sheet {
    private val ui = Handler(Looper.getMainLooper())
    private lateinit var store: Store
    private lateinit var orb: OrbView
    private lateinit var status: TextView
    private lateinit var said: TextView
    private lateinit var answer: TextView
    private lateinit var answerBox: ScrollView
    private lateinit var input: EditText
    private lateinit var card: LinearLayout
    private var sysEar: SystemEar? = null
    private var asking = false
    private var left = false

    private val ink = Color.parseColor("#EEF1FF")
    private val ink2 = Color.parseColor("#A9B2CC")
    private val ink3 = Color.parseColor("#6F7A99")
    private val link = Color.parseColor("#8FB0FF")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        Voice.init(this)
        buildUi()
        if (Agent.busy) {
            orb.state = OrbView.THINK
            status.text = "کارێک لە ئارادایە. بۆ وەستاندن دەست لە گۆیەکە بدە."
        } else if (micAllowed()) {
            ui.postDelayed({ listen() }, 220)
        }
    }

    override fun onStart() {
        super.onStart()
        Agent.sheet = this
        AgentService.instance?.sheet(true)
    }

    override fun onStop() {
        super.onStop()
        // the user went to another app: close, so the floating button comes back
        if (!asking && !isFinishing) close()
        if (Agent.sheet === this) Agent.sheet = null
        AgentService.instance?.sheet(false)
    }

    override fun onDestroy() {
        earCancel()
        sysEar?.destroy()
        if (Agent.sheet === this) Agent.sheet = null
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun close() {
        if (left) return
        left = true
        earCancel()
        if (Agent.sheet === this) Agent.sheet = null
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, android.R.anim.fade_out)
    }

    // ---------------------------------------------------------------- the sheet

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setOnClickListener { close() }
        }
        val pad = dp(20)
        card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = true
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F40E1430"))
                cornerRadii = floatArrayOf(dp(28).toFloat(), dp(28).toFloat(), dp(28).toFloat(), dp(28).toFloat(), 0f, 0f, 0f, 0f)
                setStroke(dp(1), Color.parseColor("#553F6DFF"))
            }
            setPadding(pad, dp(10), pad, pad)
        }
        card.addView(View(this).apply {
            background = GradientDrawable().apply { setColor(Color.parseColor("#33FFFFFF")); cornerRadius = dp(3).toFloat() }
        }, LinearLayout.LayoutParams(dp(40), dp(5)).apply { bottomMargin = dp(6) })

        orb = OrbView(this).apply {
            contentDescription = "گۆی زیرەکی کوردی: دەست لێبدە بۆ قسەکردن"
            setOnClickListener { orbTap() }
        }
        card.addView(orb, LinearLayout.LayoutParams(dp(118), dp(118)))

        status = TextView(this).apply {
            setTextColor(ink2); textSize = 14f; gravity = Gravity.CENTER
            text = "ئامادەم"
        }
        card.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        said = TextView(this).apply {
            setTextColor(ink); textSize = 20f; gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setLineSpacing(0f, 1.2f)
            setPadding(0, dp(8), 0, dp(4))
        }
        card.addView(said, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        answer = TextView(this).apply {
            setTextColor(ink); textSize = 16f
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setLineSpacing(0f, 1.3f)
            setTextIsSelectable(true)
        }
        answerBox = ScrollView(this).apply {
            visibility = View.GONE
            isVerticalScrollBarEnabled = false
            background = GradientDrawable().apply { setColor(Color.parseColor("#14FFFFFF")); cornerRadius = dp(18).toFloat() }
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addView(answer)
        }
        card.addView(answerBox, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1AFFFFFF")); cornerRadius = dp(24).toFloat()
                setStroke(dp(1), Color.parseColor("#22FFFFFF"))
            }
            setPadding(dp(14), dp(4), dp(6), dp(4))
        }
        input = EditText(this).apply {
            hint = "یان لێرە بنووسە…"
            setTextColor(ink); setHintTextColor(ink3); textSize = 15f
            background = null
            maxLines = 4
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_ACTION_SEND
            setHorizontallyScrolling(false)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setOnEditorActionListener { _, id, ev ->
                if (id == EditorInfo.IME_ACTION_SEND || (ev?.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)) {
                    typed(); true
                } else false
            }
            setOnFocusChangeListener { _, has -> if (has) earCancel() }
        }
        row.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_send)
            contentDescription = "ناردن"
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#5B86FF"), Color.parseColor("#5A52F0"))).apply {
                shape = GradientDrawable.OVAL
            }
            setOnClickListener { typed() }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(14)
        })

        card.addView(TextView(this).apply {
            text = "نموونە: «تلیگرام بکەرەوە» · «نامە بۆ ئەحمەد بنێرە لە واتساپ: دێم» · «نرخی دۆلار ئەمڕۆ چەندە؟»"
            setTextColor(ink3); textSize = 12f; gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        card.addView(TextView(this).apply {
            text = "ئەپەکە بکەرەوە ›"
            setTextColor(link); textSize = 14f
            setPadding(dp(8), dp(10), dp(8), dp(2))
            setOnClickListener {
                try { startActivity(Intent(this@AssistActivity, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { }
                close()
            }
        })

        root.addView(card, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM
        })
        root.setOnApplyWindowInsetsListener { _, ins ->
            val bottom = if (Build.VERSION.SDK_INT >= 30) {
                ins.getInsets(WindowInsets.Type.ime() or WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION") ins.systemWindowInsetBottom
            }
            card.setPadding(pad, dp(10), pad, pad + bottom)
            ins
        }
        setContentView(root)
        if (Build.VERSION.SDK_INT >= 30) window.setDecorFitsSystemWindows(false)
    }

    private fun showAnswer(text: String) {
        answer.text = text
        answerBox.visibility = View.VISIBLE
        val max = (resources.displayMetrics.heightPixels * 0.42f).toInt()
        answerBox.layoutParams = (answerBox.layoutParams as LinearLayout.LayoutParams).apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        answerBox.post {
            if (answerBox.height > max) {
                answerBox.layoutParams = (answerBox.layoutParams as LinearLayout.LayoutParams).apply { height = max }
            }
        }
    }

    // ---------------------------------------------------------------- listening

    private fun earBusy() = KurdishEar.listening || sysEar?.listening == true

    private fun earListen(cb: KurdishEar.Callback): Boolean {
        val pack = VoiceModels.stt(store)
        if (store.voiceLang.startsWith("ckb") && store.kurdishStt && VoiceModels.ready(this, pack)) {
            KurdishEar.listen(this, pack, cb)
            return true
        }
        val ear = sysEar ?: SystemEar(this).also { sysEar = it }
        return ear.listen(store.voiceLang, cb)
    }

    private fun earFinish() {
        if (KurdishEar.listening) KurdishEar.finish()
        sysEar?.finish()
    }

    private fun earCancel() {
        if (KurdishEar.listening) KurdishEar.cancel()
        sysEar?.cancel()
    }

    private fun micAllowed(): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        asking = true
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        return false
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        asking = false
        if (requestCode != REQ_MIC) return
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) listen()
        else status.text = "بەبێ ڕێگەی مایکرۆفۆن ناتوانم گوێ بگرم؛ دەتوانیت بنووسیت."
    }

    private fun orbTap() {
        when {
            Agent.busy -> { Agent.stop(); status.text = "دەوەستێت…" }
            earBusy() -> earFinish()
            else -> { Voice.stop(); if (micAllowed()) listen() }
        }
    }

    private fun listen() {
        if (Agent.busy || left) return
        Voice.stop()
        orb.state = OrbView.LISTEN
        status.text = "گوێ دەگرم…"
        said.text = ""
        val ok = earListen(object : KurdishEar.Callback {
            override fun onState(text: String, level: Float) {
                if (left || Agent.busy) return
                status.text = text
                orb.level = level
                orb.state = if (earBusy() && text.startsWith("گوێ")) OrbView.LISTEN else OrbView.THINK
            }

            override fun onPartial(text: String) {
                if (!left) said.text = text
            }

            override fun onHeard(text: String?) {
                if (left) return
                orb.state = OrbView.IDLE
                if (text.isNullOrBlank()) {
                    status.text = "هیچم نەبیست. دەست لە گۆیەکە بدە و دووبارە قسە بکە."
                } else {
                    said.text = text
                    submit(text, true)
                }
            }

            override fun onError(text: String) {
                if (left) return
                orb.state = OrbView.IDLE
                status.text = if (text == SystemEar.NO_LANG && store.voiceLang.startsWith("ckb"))
                    "بۆ گوێگرتنی کوردی، لە ئەپەکەدا مۆدێلی دەنگی کوردی دابەزێنە (⚙ ← دەنگی کوردی). ئێستا دەتوانیت بنووسیت."
                else text
            }
        })
        if (!ok) {
            orb.state = OrbView.IDLE
            status.text = "ناسینەوەی دەنگ لەم مۆبایلەدا ئامادە نییە. بنووسە، یان مۆدێلی دەنگی کوردی دابەزێنە."
        }
    }

    private fun typed() {
        val t = input.text.toString().trim()
        if (t.isEmpty()) return
        input.setText("")
        said.text = t
        submit(t, false)
    }

    // ---------------------------------------------------------------- handing over to the assistant

    private fun submit(raw: String, voice: Boolean) {
        val text = raw.trim()
        if (text.isEmpty()) return
        if (Agent.busy) {
            status.text = "کارێکی تر لە ئارادایە؛ تەواو بێت یان دەست لە گۆیەکە بدە بۆ وەستاندن."
            return
        }
        earCancel()
        answerBox.visibility = View.GONE
        store.append(Msg("user", text))

        // 1) «تلیگرام بکەرەوە»: at once, no internet
        val quick = Agent.phoneActions(this).quick(text)
        if (quick != null) {
            store.append(Msg("action", quick.note ?: quick.text))
            close()
            return
        }
        // 2) everyday commands done on the phone itself
        val hasKey = store.apiKey.isNotBlank()
        val cmd = Offline.parse(text)
        if (cmd != null && (cmd.always || !hasKey)) {
            Agent.voiceTurn = voice
            orb.state = OrbView.THINK
            Agent.startLocal(this, cmd)
            return
        }
        if (!hasKey) {
            val help = Offline.help(true)
            store.append(Msg("assistant", help))
            status.text = "بۆ پرسیار و کاری ئاڵۆز، کلیلی API لە ڕێکخستنەکانی ئەپەکە دابنێ."
            showAnswer(cleanText(help))
            return
        }
        // 3) everything else: the assistant, with all the phone tools
        Agent.voiceTurn = voice
        orb.state = OrbView.THINK
        status.text = "بیر دەکاتەوە…"
        Agent.start(this)
    }

    // ---------------------------------------------------------------- Agent.Sheet

    override fun onStatus(text: String) {
        if (left) return
        status.text = text
        orb.state = OrbView.THINK
    }

    override fun onReply(text: String) {
        if (left) return
        orb.state = OrbView.SPEAK
        status.text = "دەست لە گۆیەکە بدە بۆ پرسیاری تر"
        showAnswer(cleanText(text))
    }

    override fun onSpoken() {
        if (left) return
        orb.state = OrbView.IDLE
    }

    /** The assistant is about to work in other apps: get out of the way. */
    override fun leave() = close()

    companion object {
        private const val REQ_MIC = 41
    }
}
