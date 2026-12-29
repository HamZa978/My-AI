package krd.kurdishai

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class MainActivity : Activity(), Agent.Host {

    private lateinit var store: Store
    private lateinit var actions: Actions
    private lateinit var list: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var orb: OrbView
    private lateinit var status: TextView
    private lateinit var banner: TextView
    private lateinit var sendBtn: ImageButton
    private lateinit var hints: HorizontalScrollView
    private lateinit var attachRow: LinearLayout
    private lateinit var attachImg: ImageView

    private val ui = Agent.ui
    private var thinking: TextView? = null
    private var shown = 0
    private var pendingImg: String? = null
    private var cameraFile: File? = null
    private var photoForAgent = false
    @Volatile private var photoLatch: CountDownLatch? = null
    @Volatile private var photoResult: String? = null
    private var warnedNoVoice = false

    // hands-free voice conversation
    private lateinit var talkView: FrameLayout
    private lateinit var talkOrb: OrbView
    private lateinit var talkStatus: TextView
    private lateinit var talkHeard: TextView
    private lateinit var talkAnswer: TextView
    private var talkOn = false
    private var talkPhase = 0 // 0 idle · 1 listening · 2 thinking · 3 speaking
    private var talkMisses = 0
    private var talkResume = false

    private val bg = Color.parseColor("#04060D")
    private val ink = Color.parseColor("#EEF1FF")
    private val ink2 = Color.parseColor("#A9B2CC")
    private val ink3 = Color.parseColor("#7880A0")
    private val blue = Color.parseColor("#3F6DFF")
    private val violet = Color.parseColor("#5A52F0")
    private val green = Color.parseColor("#7FE3B8")
    private val glass = Color.parseColor("#1C2342")
    private val line = Color.parseColor("#2A3366")

    // ---------------------------------------------------------------- lifecycle

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = Store(this)
        actions = Actions(this)
        Voice.init(this)
        goEdgeToEdge()
        buildUi()
        render()
        Agent.host = this
        handleIntent(intent)
        if (store.apiKey.isBlank() && !isVoice(intent) && store.loadChat().isEmpty()) ui.postDelayed({ showSettings(true) }, 700)
    }

    override fun onResume() {
        super.onResume()
        Agent.host = this
        Agent.foreground = true
        AgentService.instance?.hideStatus()
        if (talkOn && talkResume && !Agent.busy) { talkResume = false; ui.postDelayed({ talkListen() }, 300) }
        if (store.loadChat().size != shown) render()
        setBusy(Agent.busy)
        refreshBanner()
    }

    override fun onPause() {
        // the microphone may not keep listening in the background: pause the conversation
        if (earBusy()) {
            earCancel()
            if (talkOn) talkResume = true
            else if (!Agent.busy) { orb.state = OrbView.IDLE; status.text = "ئامادەم" }
        }
        Agent.foreground = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= 60) KurdishEar.release() // TRIM_MEMORY_MODERATE and above
    }

    override fun onDestroy() {
        sysEar?.destroy()
        if (Agent.host === this) Agent.host = null
        super.onDestroy()
    }

    private fun isVoice(i: Intent?): Boolean {
        val a = i?.action ?: return false
        return a == Intent.ACTION_ASSIST || a == "android.intent.action.VOICE_COMMAND" || a == "krd.kurdishai.VOICE"
    }

    /** Opened from the assistant gesture or the "قسە بکە" shortcut: start talking at once. */
    private fun handleIntent(i: Intent?) {
        if (!isVoice(i)) return
        ui.postDelayed({ startTalk() }, 400)
    }

    @Deprecated("Activity API")
    override fun onBackPressed() {
        if (talkOn) endTalk(null) else super.onBackPressed()
    }

    // ---------------------------------------------------------------- UI

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun round(color: Int, radiusDp: Int, stroke: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (stroke != null) setStroke(dp(1), stroke)
        }

    private fun gradient(radiusDp: Int): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Color.parseColor("#5B86FF"), violet)).apply {
            cornerRadius = dp(radiusDp).toFloat()
        }

    @Suppress("DEPRECATION")
    private fun goEdgeToEdge() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
        } else {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    private fun iconButton(icon: Int, desc: String, fill: Int, sizeDp: Int, onClick: () -> Unit): ImageButton =
        ImageButton(this).apply {
            setImageResource(icon)
            contentDescription = desc
            background = round(fill, sizeDp / 2)
            setPadding(dp(11), dp(11), dp(11), dp(11))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            setOnClickListener { onClick() }
        }

    private fun buildUi() {
        val root = FrameLayout(this).apply {
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#0B0F2A"), bg, Color.parseColor("#071A4A"))
            )
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // top bar: settings · title · new chat
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(4))
        }
        top.addView(iconButton(R.drawable.ic_tune, "ڕێکخستنەکان", glass, 44) { showSettings(false) })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        titles.addView(TextView(this).apply {
            text = getString(R.string.app_name); setTextColor(ink); textSize = 19f
            typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        })
        status = TextView(this).apply { text = "ئامادەم"; setTextColor(ink2); textSize = 13f; gravity = Gravity.CENTER }
        titles.addView(status)
        top.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(iconButton(R.drawable.ic_new, "گفتوگۆی نوێ", glass, 44) { newChat() })
        col.addView(top)

        // permissions banner
        banner = TextView(this).apply {
            setTextColor(ink); textSize = 13.5f
            background = round(Color.parseColor("#1A2A5C"), 14, Color.parseColor("#3A5AB0"))
            setPadding(dp(14), dp(9), dp(14), dp(9))
            visibility = View.GONE
            setOnClickListener { showPermissions() }
        }
        col.addView(banner, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            leftMargin = dp(14); rightMargin = dp(14); topMargin = dp(6)
        })

        orb = OrbView(this).apply {
            contentDescription = "گفتوگۆی دەنگی"
            setOnClickListener { startTalk() }
        }
        col.addView(orb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(136)))

        scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(12)) }
        scroll.addView(list)
        col.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // suggestion chips
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(12), 0, dp(12), dp(8)) }
        listOf(
            "تلیگرام بکەرەوە", "کێ نامەی بۆ ناردووم؟", "ئەوەی لەسەر شاشەکەیە چییە؟", "کاتژمێر ٧ ی بەیانی ئالارم دابنێ",
            "لە یوتیوب گۆرانی کوردی لێبدە", "باتری مۆبایلەکەم چەندە؟", "چرا هەڵبکە"
        ).forEach { s ->
            chipRow.addView(TextView(this).apply {
                text = s; setTextColor(ink); textSize = 14f
                background = round(glass, 18, line)
                setPadding(dp(14), dp(9), dp(14), dp(9))
                setOnClickListener { send(s) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        }
        hints = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chipRow) }
        col.addView(hints)

        // photo waiting to be sent
        attachRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), dp(8))
            visibility = View.GONE
        }
        attachImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = round(glass, 14)
            clipToOutline = true
        }
        attachRow.addView(attachImg, LinearLayout.LayoutParams(dp(64), dp(64)))
        attachRow.addView(TextView(this).apply {
            text = "✕"; setTextColor(ink); textSize = 16f; gravity = Gravity.CENTER
            background = round(glass, 16, line)
            contentDescription = "لابردنی وێنە"
            setOnClickListener { clearAttach(true) }
        }, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(10) })
        col.addView(attachRow)

        // composer: text · camera · mic · send
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = round(Color.parseColor("#1A2A5C"), 28, Color.parseColor("#3A5AB0"))
            setPadding(dp(16), dp(6), dp(6), dp(6))
        }
        input = EditText(this).apply {
            hint = "بنووسە یان قسە بکە…"
            setHintTextColor(ink3); setTextColor(ink); textSize = 16f
            background = null
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            // plain text (not multi-line) so the keyboard shows a Send key; still wraps up to 5 lines
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setHorizontallyScrolling(false)
            maxLines = 5
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, id, ev ->
                if (id == EditorInfo.IME_ACTION_SEND || (ev != null && ev.keyCode == KeyEvent.KEYCODE_ENTER && ev.action == KeyEvent.ACTION_DOWN)) {
                    send(text.toString()); true
                } else false
            }
        }
        bar.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        bar.addView(iconButton(R.drawable.ic_camera, "وێنە", Color.parseColor("#22FFFFFF"), 42) { pickImage() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(4)
        })
        bar.addView(iconButton(R.drawable.ic_mic, "قسەکردن", Color.parseColor("#33FFFFFF"), 46) { startVoice() }.apply {
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
            setOnLongClickListener { startTalk(); true }
        })
        sendBtn = iconButton(R.drawable.ic_send, "ناردن", blue, 46) {
            if (Agent.busy) Agent.stop() else send(input.text.toString())
        }.apply {
            background = gradient(23)
            (layoutParams as LinearLayout.LayoutParams).marginStart = dp(6)
        }
        bar.addView(sendBtn)
        val barWrap = FrameLayout(this).apply { setPadding(dp(12), dp(2), dp(12), dp(12)) }
        barWrap.addView(bar)
        col.addView(barWrap)

        root.setOnApplyWindowInsetsListener { v, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom)
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop, ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
            }
            ins
        }
        buildTalk(root)
        setContentView(root)
    }

    /** Draws the whole conversation from the store. */
    private fun render() {
        list.removeAllViews()
        thinking = null
        val chat = store.loadChat()
        if (chat.isEmpty()) showWelcome() else chat.forEach { addBubble(it, false) }
        shown = chat.size
        hints.visibility = if (chat.isEmpty()) View.VISIBLE else View.GONE
        if (Agent.busy) {
            val t = addBubble(Msg("assistant", "…"), false)
            thinking = t
            tickDots(t)
        }
    }

    /** Adds a message to the screen and returns its text view. */
    private fun addBubble(m: Msg, animate: Boolean = true, before: View? = null): TextView {
        val tv = TextView(this).apply {
            text = if (m.role == "assistant") cleanText(m.text) else m.text
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setTextIsSelectable(true)
            setLineSpacing(0f, 1.3f)
            maxWidth = (resources.displayMetrics.widthPixels * 0.86f).toInt()
        }
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) }
        var view: View = tv
        when (m.role) {
            "user" -> {
                tv.setTextColor(Color.WHITE); tv.textSize = 16f
                tv.background = gradient(20)
                tv.setPadding(dp(16), dp(10), dp(16), dp(10))
                lp.gravity = Gravity.END
                val img = m.img
                if (img != null) {
                    val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
                    box.addView(ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = round(glass, 18)
                        clipToOutline = true
                        Images.thumb(img, 480)?.let { setImageBitmap(it) }
                    }, LinearLayout.LayoutParams(dp(200), dp(200)).apply { bottomMargin = dp(6); gravity = Gravity.END })
                    box.addView(tv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END })
                    view = box
                }
            }
            "action" -> {
                tv.setTextColor(green); tv.textSize = 13.5f
                tv.background = round(Color.parseColor("#14302A"), 14, Color.parseColor("#285E4E"))
                tv.setPadding(dp(12), dp(6), dp(12), dp(6))
                lp.gravity = Gravity.START
                lp.topMargin = dp(8)
            }
            else -> {
                tv.setTextColor(ink); tv.textSize = 16.5f
                tv.setPadding(dp(4), dp(4), dp(4), dp(4))
                lp.gravity = Gravity.START
            }
        }
        val at = if (before != null) list.indexOfChild(before) else -1
        if (at >= 0) list.addView(view, at, lp) else list.addView(view, lp)
        if (animate) {
            view.alpha = 0f; view.translationY = dp(10).toFloat()
            view.animate().alpha(1f).translationY(0f).setDuration(380).start()
        }
        scrollDown()
        return tv
    }

    private fun scrollDown() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun showWelcome() {
        val who = store.name
        val tail = if (store.apiKey.isBlank()) " ئێستا بەبێ کلیل کار دەکەم؛ بڵێ «یارمەتی» بۆ بینینی فەرمانەکان." else ""
        addBubble(Msg("assistant", "سڵاو${if (who.isNotEmpty()) " $who" else ""}! من زیرەکی کوردیم. دەتوانم ئەپەکانت بکەمەوە و لەناویاندا کار بکەم، نامەکانت بخوێنمەوە و وەڵام بدەمەوە، پەیوەندی بکەم، سەیری شاشە و کامێرا بکەم و پرسیارەکانت وەڵام بدەمەوە. بڵێ بۆ نموونە: «بە ئەحمەد لە تلیگرام بنووسە دەگەمەوە».\n\n🎙 بۆ قسەکردن لەگەڵم بە دەنگ، دەست لە گۆیەکەی سەرەوە بدە.$tail"), false)
    }

    private fun newChat() {
        if (Agent.busy) return
        store.clearChat()
        clearAttach(true)
        render()
        toast("گفتوگۆیەکی نوێ")
    }

    private fun setBusy(on: Boolean) {
        orb.state = if (on) OrbView.THINK else OrbView.IDLE
        if (!on) status.text = "ئامادەم" else if (status.text.toString() == "ئامادەم") status.text = "بیر دەکاتەوە…"
        sendBtn.setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_send)
        sendBtn.contentDescription = if (on) "وەستان" else "ناردن"
    }

    private fun tickDots(tv: TextView) {
        val frames = listOf("بیر دەکاتەوە.", "بیر دەکاتەوە..", "بیر دەکاتەوە...")
        var i = 0
        val r = object : Runnable {
            override fun run() {
                if (tv.tag == "done") return
                tv.text = frames[i % frames.size]; i++
                ui.postDelayed(this, 450)
            }
        }
        ui.post(r)
    }

    private fun refreshBanner() {
        val a11y = AgentService.enabled(this)
        val notif = NotifService.enabled(this)
        val contacts = Comms.granted(this, Manifest.permission.READ_CONTACTS)
        val direct = Comms.granted(this, Manifest.permission.CALL_PHONE) && Comms.granted(this, Manifest.permission.SEND_SMS)
        val on = listOf(a11y, notif, contacts, direct).count { it }
        if (on == 4) {
            banner.visibility = View.GONE
        } else {
            banner.visibility = View.VISIBLE
            banner.text = if (!a11y) "🔓 کۆنترۆڵی شاشە چالاک نییە ($on/4). بۆ ئەوەی لەناو ئەپەکاندا کار بکەم، لێرە دابگرە ›"
            else "🔓 $on/4 ڕێگەپێدان چالاکن. بۆ کۆنترۆڵی تەواو لێرە دابگرە ›"
        }
    }

    // ---------------------------------------------------------------- sending

    private fun send(raw: String) {
        if (Agent.busy) return
        val img = pendingImg
        var text = raw.trim()
        if (text.isEmpty() && img == null) return
        if (text.isEmpty()) text = "ئەمە چییە؟"
        input.setText("")
        clearAttach(false)
        hints.visibility = View.GONE
        val m = Msg("user", text, img)
        store.append(m)
        addBubble(m)
        shown++

        val hasKey = store.apiKey.isNotBlank()
        if (img == null) {
            // 1) instant: "X بکەرەوە" opens the app right away, no internet needed
            val quick = actions.quick(text)
            if (quick != null) {
                val a = Msg("action", quick.note ?: quick.text)
                store.append(a)
                addBubble(a)
                shown++
                return
            }
            // 2) everyday commands done on the phone itself (always for simple ones; all of them without a key)
            val cmd = Offline.parse(text)
            if (cmd != null && (cmd.always || !hasKey)) {
                working()
                Agent.startLocal(this, cmd)
                setBusy(true)
                return
            }
        }

        // 3) everything else goes to Claude, which can use all the phone tools
        if (!hasKey) {
            val help = Msg("assistant", if (img != null) "بۆ تێگەیشتن لە وێنە کلیلی API پێویستە. لە ⚙ دایبنێ." else Offline.help(true))
            store.append(help)
            addBubble(help)
            shown++
            return
        }
        working()
        Agent.start(this)
        setBusy(true)
    }

    private fun working() {
        val t = addBubble(Msg("assistant", "…"))
        thinking = t
        tickDots(t)
        status.text = "کار دەکات…"
    }

    // ---------------------------------------------------------------- Agent.Host

    override fun onNote(note: String) {
        addBubble(Msg("action", note), true, thinking)
        shown++
    }

    override fun onStatus(text: String) {
        if (Agent.busy) status.text = text
        if (talkOn && Agent.busy && talkPhase == 2) talkStatus.text = text
    }

    override fun onReply(text: String) {
        val t = thinking
        if (t != null) {
            t.tag = "done"
            t.text = cleanText(text)
        } else {
            addBubble(Msg("assistant", text))
        }
        thinking = null
        shown++
        setBusy(false)
        scrollDown()
        if (talkOn) {
            talkAnswer.text = cleanText(text)
            talkPhase = 3
            talkOrb.state = OrbView.SPEAK
            talkStatus.text = "قسە دەکەم… (بۆ بڕین دەست لە گۆیەکە بدە)"
        }
    }

    override fun onSpoken() {
        if (talkOn && talkPhase != 1) ui.postDelayed({ talkListen() }, 250)
    }

    override fun onNoVoice() {
        if (warnedNoVoice) return
        warnedNoVoice = true
        if (VoiceModels.running == null) offerKurdishVoice(true)
    }

    override fun capturePhoto(): String? {
        val latch = CountDownLatch(1)
        photoResult = null
        photoLatch = latch
        ui.post { if (!openCamera(true)) latch.countDown() }
        var waited = 0
        while (!latch.await(250, TimeUnit.MILLISECONDS)) {
            if (Agent.cancelled || ++waited > 720) break
        }
        photoLatch = null
        return photoResult
    }

    override fun askUser(question: String): Boolean {
        val latch = CountDownLatch(1)
        var yes = false
        ui.post {
            AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("زیرەکی کوردی")
                .setMessage(question)
                .setPositiveButton("بەڵێ") { _, _ -> yes = true; latch.countDown() }
                .setNegativeButton("نەخێر") { _, _ -> latch.countDown() }
                .setOnCancelListener { latch.countDown() }
                .show()
        }
        var waited = 0
        while (!latch.await(250, TimeUnit.MILLISECONDS)) {
            if (Agent.cancelled || ++waited > 240) break
        }
        return yes
    }

    // ---------------------------------------------------------------- photos

    private fun pickImage() {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setItems(arrayOf<CharSequence>("📷  وێنە بگرە", "🖼  لە گەلەری هەڵبژێرە")) { _, which ->
                if (which == 0) openCamera(false) else openGallery()
            }
            .show()
    }

    private fun openCamera(forAgent: Boolean): Boolean {
        val f = File(Store.photoDir(this), "cam_${System.currentTimeMillis()}.jpg")
        cameraFile = f
        photoForAgent = forAgent
        val i = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, PhotoProvider.uriFor(f))
            .addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_CAMERA)
            true
        } catch (e: ActivityNotFoundException) {
            cameraFile = null
            toast("ئەپی کامێرا نەدۆزرایەوە.")
            false
        }
    }

    private fun openGallery() {
        val i = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(i, REQ_GALLERY)
        } catch (e: ActivityNotFoundException) {
            toast("گەلەری نەدۆزرایەوە.")
        }
    }

    private fun photoReady(path: String?, forAgent: Boolean) {
        if (forAgent) {
            photoResult = path
            photoLatch?.countDown()
            return
        }
        if (path == null) {
            toast("وێنەکە نەخوێنرایەوە.")
            return
        }
        clearAttach(true)
        pendingImg = path
        attachImg.setImageBitmap(Images.thumb(path, 160))
        attachRow.visibility = View.VISIBLE
        input.requestFocus()
    }

    private fun clearAttach(deleteFile: Boolean) {
        val p = pendingImg
        if (deleteFile && p != null) File(p).delete()
        pendingImg = null
        attachImg.setImageBitmap(null)
        attachRow.visibility = View.GONE
    }

    // ---------------------------------------------------------------- results from other screens

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_CAMERA -> {
                val f = cameraFile
                val forAgent = photoForAgent
                cameraFile = null
                photoForAgent = false
                if (resultCode == RESULT_OK && f != null && f.exists() && f.length() > 0) {
                    Thread {
                        val out = Images.prepare(this) { FileInputStream(f) }
                        f.delete()
                        ui.post { photoReady(out?.path, forAgent) }
                    }.start()
                } else {
                    f?.delete()
                    photoReady(null, forAgent)
                }
            }
            REQ_GALLERY -> {
                val uri = data?.data
                if (resultCode == RESULT_OK && uri != null) {
                    Thread {
                        val out = Images.prepare(this) { contentResolver.openInputStream(uri) }
                        ui.post { photoReady(out?.path, false) }
                    }.start()
                }
            }
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_TALK) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) startTalk()
            else toast("بۆ گفتوگۆی دەنگی ڕێگەی مایکرۆفۆن پێویستە.")
            return
        }
        if (requestCode == REQ_MIC) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) startVoice()
            else toast("بۆ گوێگرتن ڕێگەی مایکرۆفۆن پێویستە.")
            return
        }
        if (requestCode != REQ_PERM) return
        refreshBanner()
        if (grantResults.any { it != PackageManager.PERMISSION_GRANTED }) {
            toast("ڕێگە نەدرا. دەتوانیت لە App info ← Permissions چالاکی بکەیت.")
        } else {
            toast("چالاک کرا ✓")
        }
    }

    // ---------------------------------------------------------------- voice in

    // ---------------------------------------------------------------- listening (always inside the app)

    private var sysEar: SystemEar? = null

    private fun earBusy() = KurdishEar.listening || sysEar?.listening == true

    /**
     * Listens with the best engine on this phone, inside the app's own screen:
     * the downloaded Kurdish model first, otherwise the phone's recognizer without its pop-up.
     * False when neither can listen.
     */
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

    private fun micAllowed(req: Int): Boolean {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return true
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), req)
        return false
    }

    /** The 🎙 button: one request by voice; the words appear in the text box as they are heard. */
    private fun startVoice() {
        if (earBusy()) { earFinish(); return }
        if (Agent.busy) return
        if (!micAllowed(REQ_MIC)) return
        Voice.stop()
        val before = input.text.toString()
        orb.state = OrbView.LISTEN
        status.text = "گوێ دەگرم…"
        val ok = earListen(object : KurdishEar.Callback {
            override fun onState(text: String, level: Float) {
                if (Agent.busy) return
                status.text = text
                orb.level = level
                orb.state = if (earBusy() && text.startsWith("گوێ")) OrbView.LISTEN else OrbView.THINK
            }

            override fun onPartial(text: String) {
                input.setText(if (before.isBlank()) text else "$before $text")
            }

            override fun onHeard(text: String?) {
                if (!Agent.busy) { orb.state = OrbView.IDLE; status.text = "ئامادەم" }
                if (text == null) {
                    input.setText(before)
                    toast("هیچ قسەیەکم نەبیست. نزیکتر قسە بکە و دووبارە هەوڵبدەرەوە.")
                } else {
                    input.setText("")
                    send(if (before.isBlank()) text else "$before $text")
                }
            }

            override fun onError(text: String) {
                if (!Agent.busy) { orb.state = OrbView.IDLE; status.text = "ئامادەم" }
                input.setText(before)
                if (text == SystemEar.NO_LANG && store.voiceLang.startsWith("ckb")) offerKurdishVoice(false) else toast(text)
            }
        })
        if (!ok) {
            orb.state = OrbView.IDLE
            status.text = "ئامادەم"
            offerKurdishVoice(false)
        }
    }

    // ---------------------------------------------------------------- hands-free voice conversation

    private fun buildTalk(root: FrameLayout) {
        talkView = FrameLayout(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.parseColor("#0B0F2A"), bg, Color.parseColor("#0A1F5C")))
            visibility = View.GONE
            isClickable = true // nothing behind it reacts while talking
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(12), dp(20), dp(20))
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(TextView(this).apply {
            text = "گفتوگۆی دەنگی"; setTextColor(ink); textSize = 18f; typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(TextView(this).apply {
            text = "✕"; setTextColor(ink); textSize = 18f; gravity = Gravity.CENTER
            background = round(glass, 22, line)
            contentDescription = "کۆتایی گفتوگۆ"
            setOnClickListener { endTalk(null) }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        col.addView(top, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        talkOrb = OrbView(this).apply {
            contentDescription = "گۆی زیرەکی کوردی: دەست لێدان بۆ قسەکردن یان بڕین"
            setOnClickListener { talkTap() }
        }
        col.addView(talkOrb, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(280)))
        talkStatus = TextView(this).apply { setTextColor(Color.parseColor("#8FB0FF")); textSize = 15f; gravity = Gravity.CENTER }
        col.addView(talkStatus)
        talkHeard = TextView(this).apply {
            setTextColor(ink2); textSize = 14f; gravity = Gravity.CENTER; maxLines = 3
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setPadding(0, dp(14), 0, dp(6))
        }
        col.addView(talkHeard)
        talkAnswer = TextView(this).apply {
            setTextColor(ink); textSize = 18f; gravity = Gravity.CENTER
            setLineSpacing(0f, 1.35f)
            textDirection = View.TEXT_DIRECTION_FIRST_STRONG
            setTextIsSelectable(true)
        }
        col.addView(ScrollView(this).apply { addView(talkAnswer) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        col.addView(TextView(this).apply {
            text = "دەست لە گۆیەکە بدە بۆ قسەکردن یان بڕینی وەڵام · بڵێ «بەسە» بۆ کۆتایی"
            setTextColor(ink3); textSize = 12.5f; gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        talkView.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(talkView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Starts the hands-free conversation: listen → answer aloud → listen again, until «بەسە» or ✕. */
    private fun startTalk() {
        if (talkOn) return
        if (!micAllowed(REQ_TALK)) return
        earCancel()
        talkOn = true; talkMisses = 0; talkResume = false
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        talkView.visibility = View.VISIBLE
        talkHeard.text = ""
        talkAnswer.text = if (store.apiKey.isBlank())
            "بەبێ کلیلی API تەنها فەرمانە ڕۆژانەکان تێدەگەم (ئەپ کردنەوە، پەیوەندی، ئالارم …). بۆ گفتوگۆی ئازاد کلیلی API لە ⚙ دابنێ." else ""
        Voice.stop()
        if (Agent.busy) { talkPhase = 2; talkOrb.state = OrbView.THINK; talkStatus.text = "کار دەکەم…"; return }
        if (Voice.hasKurdishVoice()) talkSay("فەرموو، گوێم لێتە.") else talkListen()
    }

    private fun talkListen() {
        if (!talkOn || Agent.busy || earBusy()) return
        if (!Agent.foreground) { talkResume = true; return }
        talkPhase = 1
        talkOrb.state = OrbView.LISTEN
        talkStatus.text = "گوێم لێتە… قسە بکە"
        val ok = earListen(object : KurdishEar.Callback {
            override fun onState(text: String, level: Float) {
                if (!talkOn) return
                talkOrb.level = level
                if (!text.startsWith("گوێ")) { talkPhase = 2; talkOrb.state = OrbView.THINK; talkStatus.text = text }
            }

            override fun onPartial(text: String) {
                if (talkOn) talkHeard.text = "تۆ: $text"
            }

            override fun onHeard(text: String?) {
                if (!talkOn) return
                if (text == null) {
                    if (++talkMisses >= 2) endTalk("کەس قسەی نەکرد، بۆیە گفتوگۆی دەنگی وەستا.") else talkListen()
                    return
                }
                talkMisses = 0
                talkHeard.text = "تۆ: $text"
                if (text.length < 30 && GOODBYE.any { text.contains(it) }) {
                    talkAnswer.text = "باشە، هەر کاتێک ویستت دەست لە گۆیەکە بدە."
                    talkPhase = 3; talkOrb.state = OrbView.SPEAK
                    if (!Voice.speak("باشە، هەر کاتێک ویستت بانگم بکە.") { endTalk(null) }) endTalk(null)
                    return
                }
                talkPhase = 2
                talkOrb.state = OrbView.THINK
                talkStatus.text = "بیر دەکەمەوە…"
                talkAnswer.text = ""
                Agent.voiceTurn = true
                send(text)
                if (!Agent.busy) {
                    // answered at once on the phone: an app was opened (we leave), or a short help text
                    Agent.voiceTurn = false
                    val last = store.loadChat().lastOrNull()
                    if (last == null || last.role == "action") { endTalk(null); return }
                    talkAnswer.text = cleanText(last.text)
                    talkSay(last.text)
                }
            }

            override fun onError(text: String) {
                if (text == SystemEar.NO_LANG && store.voiceLang.startsWith("ckb")) { endTalk(null); offerKurdishVoice(false) }
                else endTalk(text)
            }
        })
        if (!ok) { endTalk(null); offerKurdishVoice(false) }
    }

    /** Reads [text] aloud inside the conversation, then listens again. */
    private fun talkSay(text: String) {
        talkPhase = 3
        talkOrb.state = OrbView.SPEAK
        talkStatus.text = "قسە دەکەم… (بۆ بڕین دەست لە گۆیەکە بدە)"
        if (!Voice.speak(cleanText(text).take(600)) { if (talkOn && talkPhase == 3) talkListen() }) talkListen()
    }

    /** The orb: speak now, finish speaking, or cut the answer. */
    private fun talkTap() {
        when (talkPhase) {
            1 -> earFinish()
            2 -> if (Agent.busy) Agent.stop()
            3 -> { Voice.stop(); talkPhase = 0; talkListen() }
            else -> talkListen()
        }
    }

    private fun endTalk(msg: String?) {
        if (!talkOn) return
        talkOn = false; talkPhase = 0; talkResume = false
        earCancel()
        Voice.stop()
        Agent.voiceTurn = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        talkView.visibility = View.GONE
        talkOrb.state = OrbView.IDLE
        orb.state = if (Agent.busy) OrbView.THINK else OrbView.IDLE
        if (msg != null) toast(msg)
    }

    /** No Kurdish voice on this phone: offer the on-phone Kurdish models. */
    private fun offerKurdishVoice(speaking: Boolean) {
        AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("دەنگی کوردی")
            .setMessage(
                if (speaking) "ئەم مۆبایلە دەنگی کوردیی نییە، بۆیە وەڵامەکان بە دەنگ ناخوێنرێنەوە.\n\nدەتەوێت دەنگی کوردیی Vekol دابەزێنیت؟ نزیکەی ٧٧ MB یە، یەکجار دادەبەزێت و دواتر بەبێ ئینتەرنێت کار دەکات."
                else "خزمەتگوزاریی دەنگی ئەم مۆبایلە کوردی ناناسێتەوە.\n\nدەتەوێت مۆدێلی گوێگرتنی کوردی دابەزێنیت؟ یەکجار دادەبەزێت و دواتر لەناو ئەپەکەدا، بەبێ ئینتەرنێت، کار دەکات."
            )
            .setPositiveButton("بەڵێ") { _, _ -> showVoiceSettings(if (speaking) VoiceModels.TTS else VoiceModels.stt(store)) }
            .setNegativeButton("ئێستا نا", null)
            .show()
    }

    // ---------------------------------------------------------------- permissions

    private fun openSafely(vararg intents: Intent) {
        for (i in intents) {
            try {
                startActivity(i)
                return
            } catch (e: Exception) {
                // try the next one
            }
        }
        toast("ئەم لاپەڕەیە لەم مۆبایلەدا نەدۆزرایەوە.")
    }

    private fun openAccessibility() {
        val list = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        if (Build.VERSION.SDK_INT >= 31) {
            val detail = Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS")
                .putExtra(Intent.EXTRA_COMPONENT_NAME, ComponentName(this, AgentService::class.java).flattenToString())
            openSafely(detail, list)
        } else openSafely(list)
        toast("«زیرەکی کوردی» هەڵبژێرە و چالاکی بکە.")
    }

    private fun openNotificationAccess() {
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        if (Build.VERSION.SDK_INT >= 30) {
            val detail = Intent("android.settings.NOTIFICATION_LISTENER_DETAIL_SETTINGS")
                .putExtra("android.provider.extra.NOTIFICATION_LISTENER_COMPONENT_NAME", ComponentName(this, NotifService::class.java).flattenToString())
            openSafely(detail, list)
        } else openSafely(list)
        toast("«زیرەکی کوردی» چالاک بکە.")
    }

    private fun openAppInfo() {
        openSafely(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun showPermissions() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        var dlg: AlertDialog? = null
        box.addView(TextView(this).apply {
            text = "بۆ ئەوەی بتوانم لەناو ئەپەکانی تردا کار بکەم، ئەمانە چالاک بکە:"
            setTextColor(ink2); textSize = 13.5f
            setPadding(0, 0, 0, dp(6))
        })
        fun row(title: String, sub: String, on: Boolean, action: () -> Unit) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener {
                    dlg?.dismiss()
                    action()
                }
            }
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            texts.addView(TextView(this).apply { text = title; setTextColor(ink); textSize = 16f; typeface = Typeface.DEFAULT_BOLD })
            texts.addView(TextView(this).apply { text = sub; setTextColor(ink2); textSize = 13f })
            r.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(TextView(this).apply {
                text = if (on) "✓ چالاکە" else "چالاک بکە"
                setTextColor(if (on) green else Color.WHITE)
                textSize = 13.5f
                background = if (on) null else round(blue, 14)
                setPadding(dp(12), dp(6), dp(12), dp(6))
            })
            box.addView(r)
        }
        row("کۆنترۆڵی شاشە", "دەستلێدان، نووسین و بینینی شاشە لەناو ئەپەکان", AgentService.enabled(this)) { openAccessibility() }
        row("ئاگادارییەکان", "خوێندنەوە و وەڵامدانەوەی نامە نوێیەکان", NotifService.enabled(this)) { openNotificationAccess() }
        row("ناوەکان", "بۆ «پەیوەندی بکە بە ئەحمەد»", Comms.granted(this, Manifest.permission.READ_CONTACTS)) {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_PERM)
        }
        row(
            "پەیوەندی و SMS ی ڕاستەوخۆ", "دوای پرسیاری تۆ، خۆم پەیوەندی دەکەم و دەینێرم",
            Comms.granted(this, Manifest.permission.CALL_PHONE) && Comms.granted(this, Manifest.permission.SEND_SMS)
        ) {
            requestPermissions(arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.SEND_SMS), REQ_PERM)
        }
        box.addView(TextView(this).apply {
            text = "ئەگەر ئەندرۆید نووسی «Restricted setting» یان دوگمەکە ناچالاک بوو: App info ← ⋮ (سەرەوە) ← Allow restricted settings، پاشان دووبارە هەوڵبدەرەوە."
            setTextColor(ink3); textSize = 12.5f
            setPadding(0, dp(10), 0, dp(4))
        })
        box.addView(TextView(this).apply {
            text = "کردنەوەی App info ›"
            setTextColor(Color.parseColor("#8FB0FF")); textSize = 14f
            setPadding(0, dp(6), 0, dp(10))
            setOnClickListener { dlg?.dismiss(); openAppInfo() }
        })
        dlg = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("ڕێگەپێدانەکان")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("داخستن", null)
            .create()
        dlg.show()
    }

    // ---------------------------------------------------------------- settings

    private fun showSettings(firstRun: Boolean) {
        val pad = dp(20)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(pad, dp(8), pad, 0)
        }
        fun label(s: String) = TextView(this).apply {
            text = s; setTextColor(ink); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(14), 0, dp(4))
        }
        fun note(s: String) = TextView(this).apply { text = s; setTextColor(ink2); textSize = 13f }

        if (firstRun) box.addView(note("کلیل ئارەزوومەندانەیە: فەرمانە ڕۆژانەکان (ئەپ کردنەوە، پەیوەندی، واتساپ، ئالارم، چرا …) بەبێ کلیل کار دەکەن. بۆ گفتوگۆی ئازاد و کاری ئاڵۆز کلیلی API دابنێ."))
        box.addView(label("کلیلی API (Anthropic)"))
        val key = EditText(this).apply {
            setText(store.apiKey); hint = "sk-ant-…"
            setTextColor(ink); setHintTextColor(ink3); textSize = 14f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            textDirection = View.TEXT_DIRECTION_LTR
        }
        box.addView(key)
        box.addView(note("لە console.anthropic.com وەریبگرە. تەنها لەسەر ئەم مۆبایلە هەڵدەگیرێت و بە هیچ کەسێکی مەدە."))

        var dlg: AlertDialog? = null
        box.addView(TextView(this).apply {
            text = "🔓 ڕێگەپێدانەکان (کۆنترۆڵی شاشە، ئاگادارییەکان، ناوەکان) ›"
            setTextColor(Color.parseColor("#8FB0FF")); textSize = 14.5f
            setPadding(0, dp(16), 0, dp(4))
            setOnClickListener { dlg?.dismiss(); showPermissions() }
        })

        box.addView(TextView(this).apply {
            text = "🎙 دەنگی کوردی: قسەکردن و گوێگرتن بەبێ ئینتەرنێت ›"
            setTextColor(Color.parseColor("#8FB0FF")); textSize = 14.5f
            setPadding(0, dp(6), 0, dp(4))
            setOnClickListener { dlg?.dismiss(); showVoiceSettings(null) }
        })

        box.addView(label("مۆدێل"))
        val models = RadioGroup(this)
        val modelOpts = listOf(
            Store.MODEL_FAST to "خێرا و هەرزان (Haiku 5.5)",
            Store.MODEL_BALANCED to "هاوسەنگ (Sonnet 5.6)",
            Store.MODEL_SMART to "پڕۆفیشناڵ (Opus 5.6) — پێشنیار",
            Store.MODEL_TOP to "بەهێزترین (Fable 5.2) — گرانترە"
        )
        modelOpts.forEachIndexed { i, (id, title) ->
            models.addView(RadioButton(this).apply { this.id = 100 + i; text = title; setTextColor(ink); isChecked = store.model == id })
        }
        box.addView(models)

        box.addView(label("زمانی ناسینەوەی دەنگ"))
        val langs = RadioGroup(this)
        val langOpts = listOf("ckb-IQ" to "کوردی", "ar-IQ" to "عەرەبی", "en-US" to "English")
        langOpts.forEachIndexed { i, (id, title) ->
            langs.addView(RadioButton(this).apply { this.id = 200 + i; text = title; setTextColor(ink); isChecked = store.voiceLang == id })
        }
        box.addView(langs)
        box.addView(note("بۆ کوردی، مۆدێلی گوێگرتنی کوردی لە «دەنگی کوردی» دابەزێنە؛ ئەگەر دانەبەزێنرابێت، ناسینەوەی دەنگی مۆبایل بەکاردێت."))

        val confirmBox = CheckBox(this).apply {
            text = "پێش ناردن، پەیوەندیکردن، پارەدان و سڕینەوە لێم بپرسە"
            setTextColor(ink); isChecked = store.confirm
        }
        box.addView(confirmBox)
        val speakBox = CheckBox(this).apply { text = "وەڵامەکان بە دەنگ بخوێنەرەوە"; setTextColor(ink); isChecked = store.speak }
        box.addView(speakBox)
        val webBox = CheckBox(this).apply {
            text = "گەڕانی ڕاستەوخۆ لە ئینتەرنێت (هەواڵ، نرخ، ئەنجام)"; setTextColor(ink); isChecked = store.webSearch
        }
        box.addView(webBox)
        if (store.webBlocked) box.addView(note("گەڕانی ئینتەرنێت بۆ ئەم کلیلە چالاک نییە؛ لە console.anthropic.com ← Privacy چالاکی بکە، پاشان ئەم خانەیە دووبارە دابگرە."))
        val orbBox = CheckBox(this).apply {
            text = "دوگمەی شناوەر لەسەر هەموو ئەپەکان (پێویستی بە کۆنترۆڵی شاشەیە)"; setTextColor(ink); isChecked = store.floatOrb
        }
        box.addView(orbBox)
        box.addView(note("دەست لە دوگمەکە بدە و قسە بکە؛ ڕایبکێشە بۆ گواستنەوە؛ دەستی پێوە بگرە بۆ کردنەوەی ئەپەکە. هەروەها لە Quick Settings خانەی «زیرەکی کوردی» زیاد بکە."))

        box.addView(label("بیرەوەری"))
        val facts = store.facts()
        box.addView(note(if (facts.isEmpty()) "هێشتا هیچی لەبیر نییە. بڵێ «لەبیرت بێت کە…»." else facts.takeLast(6).joinToString("\n") { "• $it" } + if (facts.size > 6) "\n… (${Offline.ku(facts.size)} دانە)" else ""))
        if (facts.isNotEmpty()) box.addView(TextView(this).apply {
            text = "سڕینەوەی هەموو بیرەوەرییەکان"
            setTextColor(Color.parseColor("#FF8A8A")); textSize = 14f
            setPadding(0, dp(8), 0, dp(4))
            setOnClickListener { store.clearFacts(); text = "✓ سڕایەوە"; isEnabled = false }
        })

        box.addView(label("ناوت"))
        val nameIn = EditText(this).apply { setText(store.name); setTextColor(ink); setHintTextColor(ink3); hint = "ناوەکەت" }
        box.addView(nameIn)

        val sv = ScrollView(this).apply { addView(box) }
        dlg = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("ڕێکخستنەکان")
            .setView(sv)
            .setPositiveButton("پاشەکەوتکردن") { _, _ ->
                store.apiKey = key.text.toString()
                val mi = models.checkedRadioButtonId - 100
                if (mi in modelOpts.indices) store.model = modelOpts[mi].first
                val li = langs.checkedRadioButtonId - 200
                if (li in langOpts.indices) store.voiceLang = langOpts[li].first
                store.confirm = confirmBox.isChecked
                store.speak = speakBox.isChecked
                if (webBox.isChecked) store.webBlocked = false
                store.webSearch = webBox.isChecked
                store.floatOrb = orbBox.isChecked
                AgentService.instance?.syncOrb()
                store.name = nameIn.text.toString()
                toast("پاشەکەوت کرا")
            }
            .setNegativeButton("داخستن", null)
            .setNeutralButton("سڕینەوەی گفتوگۆ") { _, _ -> newChat() }
            .create()
        dlg.show()
    }

    /**
     * Kurdish voice: download, try, choose and delete the speaking and listening models.
     * [autoStart]: begin downloading this pack right away.
     */
    private fun showVoiceSettings(autoStart: VoiceModels.Pack?) {
        val pad = dp(20)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(pad, dp(8), pad, dp(8))
        }
        fun label(s: String) = TextView(this).apply {
            text = s; setTextColor(ink); textSize = 15.5f; typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(18), 0, dp(4))
        }
        fun note(s: String) = TextView(this).apply { text = s; setTextColor(ink2); textSize = 13f; setLineSpacing(0f, 1.25f) }
        fun pill(s: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
            text = s; setTextColor(Color.WHITE); textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(10), dp(18), dp(10))
            background = if (primary) gradient(22) else round(glass, 22, line)
            setOnClickListener { onClick() }
        }
        fun row() = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(4))
        }
        fun LinearLayout.addPill(v: View) = addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8) })
        fun mb(n: Int) = VoiceModels.num(n) + " MB"

        box.addView(note("مۆدێلەکان یەکجار دادەبەزێنرێن و دواتر بەبێ ئینتەرنێت لەسەر مۆبایلەکەت کار دەکەن. دەنگەکەت بۆ هیچ شوێنێک نانێردرێت."))

        // speaking
        box.addView(label("🔊 قسەکردن: خوێندنەوەی وەڵامەکان"))
        val ttsStatus = note("")
        box.addView(ttsStatus)
        val ttsRow = row()
        box.addView(ttsRow)
        val useTts = CheckBox(this).apply { text = "وەڵامە کوردییەکان بەم دەنگە بخوێنەرەوە"; setTextColor(ink); isChecked = store.kurdishTts }
        box.addView(useTts)
        box.addView(note("خێرایی"))
        val speeds = listOf(0.85f to "هێواش", 1f to "ئاسایی", 1.15f to "خێرا")
        val speedGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        speeds.forEachIndexed { i, (v, t) ->
            speedGroup.addView(RadioButton(this).apply { id = 300 + i; text = t; setTextColor(ink); isChecked = abs(store.ttsSpeed - v) < 0.01f })
        }
        box.addView(speedGroup)
        box.addView(note("دەنگ"))
        val voiceGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        listOf("دەنگی یەکەم", "دەنگی دووەم (تاقیکاری)").forEachIndexed { i, t ->
            voiceGroup.addView(RadioButton(this).apply { id = 320 + i; text = t; setTextColor(ink); isChecked = store.ttsVoice == i })
        }
        box.addView(voiceGroup)
        fun chosenSpeed() = speeds.getOrNull(speedGroup.checkedRadioButtonId - 300)?.first ?: 1f
        fun chosenVoice() = (voiceGroup.checkedRadioButtonId - 320).coerceIn(0, 1)

        // listening
        box.addView(label("🎙 گوێگرتن: ناسینەوەی قسەی کوردی"))
        val sttGroup = RadioGroup(this)
        val sttOpts = listOf(VoiceModels.STT_BASE to "وردتر: نزیکەی ${mb(VoiceModels.STT_BASE.approxMb)}، بیرگەی زیاتری دەوێت", VoiceModels.STT_TINY to "سووک و خێرا: نزیکەی ${mb(VoiceModels.STT_TINY.approxMb)}، کەمێک کەمتر ورد")
        sttOpts.forEachIndexed { i, (pk, t) ->
            sttGroup.addView(RadioButton(this).apply { id = 340 + i; text = t; setTextColor(ink); isChecked = VoiceModels.stt(store) === pk })
        }
        box.addView(sttGroup)
        val sttStatus = note("")
        box.addView(sttStatus)
        val sttRow = row()
        box.addView(sttRow)
        val useStt = CheckBox(this).apply { text = "کاتێک زمانی دەنگ کوردییە، ئەم مۆدێلە بەکاربهێنە"; setTextColor(ink); isChecked = store.kurdishStt }
        box.addView(useStt)
        box.addView(note("لە کاتی قسەکردندا، کاتێک بێدەنگ بوویت خۆی تەواو دەکات؛ یان دووبارە دوگمەی مایک دابگرە."))
        box.addView(note("💬 گفتوگۆی دەنگی: دەست لە گۆیەکەی سەرەوە بدە (یان پەنجە لەسەر 🎙 ڕابگرە). گوێ دەگرێت، وەڵام دەداتەوە، و دووبارە گوێ دەگرێتەوە؛ بڵێ «بەسە» بۆ کۆتایی."))
        fun chosenStt() = sttOpts.getOrNull(sttGroup.checkedRadioButtonId - 340)?.first ?: VoiceModels.STT_BASE

        // download rules and credit
        val wifiBox = CheckBox(this).apply { text = "تەنها بە Wi-Fi دابەزێنە"; setTextColor(ink); isChecked = store.wifiOnly }
        box.addView(TextView(this).apply { setPadding(0, dp(10), 0, 0) })
        box.addView(wifiBox)
        box.addView(note("مۆدێلەکان: Vekol لە Revge (ڕێڤگە)، مۆڵەتی CC BY-NC 4.0؛ تەنها بۆ بەکارهێنانی نابازرگانی. ئامرازی ڕاکردن: ONNX Runtime."))

        fun saveChoices() {
            store.kurdishTts = useTts.isChecked
            store.kurdishStt = useStt.isChecked
            store.ttsSpeed = chosenSpeed()
            store.ttsVoice = chosenVoice()
            store.sttModel = if (chosenStt() === VoiceModels.STT_TINY) "tiny" else "base"
            store.wifiOnly = wifiBox.isChecked
        }

        fun startDl(p: VoiceModels.Pack, refresh: () -> Unit) {
            if (!VoiceModels.start(this, p, wifiBox.isChecked)) toast("دابەزاندنێکی تر لە کاردایە؛ تەواو بێت یان بیوەستێنە.")
            refresh()
        }

        lateinit var refresh: () -> Unit
        refresh = {
            val tts = VoiceModels.TTS
            ttsRow.removeAllViews()
            when {
                VoiceModels.running === tts -> {
                    ttsStatus.text = VoiceModels.status().ifEmpty { "دەست پێدەکات…" }
                    ttsRow.addPill(pill("وەستاندن", false) { VoiceModels.cancel() })
                }
                VoiceModels.ready(this, tts) -> {
                    ttsStatus.text = "✓ ئامادەیە (${mb(VoiceModels.sizeMb(this, tts))})"
                    ttsRow.addPill(pill("▶ تاقیکردنەوە", true) { KurdishTts.speak(this, SAMPLE, chosenSpeed(), chosenVoice()) })
                    ttsRow.addPill(pill("سڕینەوە", false) { VoiceModels.delete(this, tts); refresh() })
                }
                else -> {
                    ttsStatus.text = "دانەبەزێنراوە · نزیکەی ${mb(tts.approxMb)}"
                    ttsRow.addPill(pill("دابەزاندن", true) { startDl(tts, refresh) })
                }
            }
            val stt = chosenStt()
            sttRow.removeAllViews()
            when {
                VoiceModels.running === stt -> {
                    sttStatus.text = VoiceModels.status().ifEmpty { "دەست پێدەکات…" }
                    sttRow.addPill(pill("وەستاندن", false) { VoiceModels.cancel() })
                }
                VoiceModels.ready(this, stt) -> {
                    sttStatus.text = "✓ ئامادەیە (${mb(VoiceModels.sizeMb(this, stt))})"
                    sttRow.addPill(pill("سڕینەوە", false) { VoiceModels.delete(this, stt); refresh() })
                }
                else -> {
                    sttStatus.text = "دانەبەزێنراوە"
                    sttRow.addPill(pill("دابەزاندن", true) { startDl(stt, refresh) })
                }
            }
            if (VoiceModels.running != null && VoiceModels.running !== tts && VoiceModels.running !== stt) {
                sttStatus.text = "مۆدێلێکی تر دادەبەزێت: " + VoiceModels.status()
            }
        }
        sttGroup.setOnCheckedChangeListener { _, _ -> refresh() }
        VoiceModels.listener = object : VoiceModels.Listener {
            override fun onProgress(p: VoiceModels.Pack, text: String, done: Boolean, error: String?) {
                if (done) {
                    if (error != null) toast(error)
                    else if (p === VoiceModels.TTS) { useTts.isChecked = true; store.kurdishTts = true; KurdishTts.warmUp(this@MainActivity) }
                    else { useStt.isChecked = true; store.kurdishStt = true }
                    refresh()
                } else {
                    if (p === VoiceModels.TTS) ttsStatus.text = text
                    else if (p === chosenStt()) sttStatus.text = text
                }
            }
        }
        refresh()
        if (autoStart != null && !VoiceModels.ready(this, autoStart) && VoiceModels.running == null) startDl(autoStart, refresh)

        val sv = ScrollView(this).apply { addView(box) }
        val dlg = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("دەنگی کوردی")
            .setView(sv)
            .setPositiveButton("پاشەکەوتکردن") { _, _ -> saveChoices(); toast("پاشەکەوت کرا") }
            .setNegativeButton("داخستن", null)
            .create()
        dlg.setOnDismissListener {
            VoiceModels.listener = object : VoiceModels.Listener {
                override fun onProgress(p: VoiceModels.Pack, text: String, done: Boolean, error: String?) {
                    if (!done) return
                    if (error != null) { if (error != "وەستێنرا.") toast("دەنگی کوردی: $error") }
                    else {
                        if (p === VoiceModels.TTS) { store.kurdishTts = true; KurdishTts.warmUp(this@MainActivity) } else store.kurdishStt = true
                        toast(if (p === VoiceModels.TTS) "دەنگی کوردی ئامادەیە ✓" else "گوێگرتنی کوردی ئامادەیە ✓")
                    }
                }
            }
        }
        dlg.show()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQ_CAMERA = 42
        private const val REQ_GALLERY = 43
        private const val REQ_PERM = 44
        private const val REQ_MIC = 45
        private const val REQ_TALK = 46
        private val GOODBYE = listOf("بەسە", "بەسیەتی", "خوات لەگەڵ", "خوا لەگەڵ", "خوداحافیز", "خودا حافیز", "خواحافیز", "کۆتایی پێبهێنە", "کۆتایی پێ بهێنە", "داخە", "دایخە")
        private const val SAMPLE = "سڵاو! من زیرەکی کوردیم. ئێستا بە دەنگی کوردی قسەت بۆ دەکەم، بێ ئەوەی پێویستم بە ئینتەرنێت بێت."
    }
}
