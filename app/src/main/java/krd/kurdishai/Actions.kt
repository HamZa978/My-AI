package krd.kurdishai

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.view.KeyEvent
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Result of one phone action: [text] goes back to Claude, [note] is shown to the user,
 * [image] is a base64 JPEG for Claude to look at, [screen] marks a (large) screen reading.
 */
data class ActResult(
    val text: String,
    val error: Boolean = false,
    val note: String? = null,
    val image: String? = null,
    val screen: Boolean = false
)

/** Opening apps and other phone intents. Run [run], [openApp] and [start] on the main thread. */
class Actions(ctx: Context) {
    val ctx: Context = ctx.applicationContext ?: ctx
    private val pm: PackageManager = this.ctx.packageManager

    data class App(val label: String, val pkg: String, val norm: String)

    private class Known(val names: List<String>, val pkgs: List<String>, val special: String? = null)

    private val known = listOf(
        Known(listOf("telegram", "تلیگرام", "تێلێگرام", "تلگرام", "تەلەگرام", "تیلیگرام", "تێلگرام", "تلیگڕام"),
            listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram", "org.telegram.plus")),
        Known(listOf("whatsapp", "واتساپ", "واتسئاپ", "وەتساپ", "واتسەپ", "واتس ئەپ"), listOf("com.whatsapp", "com.whatsapp.w4b")),
        Known(listOf("youtube", "یوتیوب", "یووتیوب", "یوتوب", "یوتووب"), listOf("com.google.android.youtube")),
        Known(listOf("instagram", "ئینستاگرام", "ئینستا", "ئینستەگرام", "انستاگرام"), listOf("com.instagram.android")),
        Known(listOf("facebook", "فەیسبووک", "فەیسبوک", "فەیس", "فیسبوک"), listOf("com.facebook.katana", "com.facebook.lite")),
        Known(listOf("messenger", "مەسنجەر", "ماسنجەر", "مسنجر"), listOf("com.facebook.orca", "com.facebook.mlite")),
        Known(listOf("snapchat", "سناپچات", "سناپ"), listOf("com.snapchat.android")),
        Known(listOf("tiktok", "تیکتۆک", "تیکتوک", "تیک تۆک"), listOf("com.zhiliaoapp.musically", "com.ss.android.ugc.trill")),
        Known(listOf("viber", "ڤایبەر", "ڤایبر", "وایبەر", "فایبەر"), listOf("com.viber.voip")),
        Known(listOf("chrome", "کرۆم", "گووگڵ کرۆم", "کروم"), listOf("com.android.chrome")),
        Known(listOf("google", "گووگڵ", "گوگڵ", "گوگل"), listOf("com.google.android.googlequicksearchbox")),
        Known(listOf("maps", "google maps", "نەخشە", "نەخشەکان", "ماپ", "گووگڵ ماپ"), listOf("com.google.android.apps.maps")),
        Known(listOf("gmail", "جیمەیڵ", "جیمێڵ", "جیمەیل"), listOf("com.google.android.gm")),
        Known(listOf("play store", "پلەی ستۆر", "پلەیستۆر", "گووگڵ پلەی"), listOf("com.android.vending")),
        Known(listOf("spotify", "سپۆتیفای"), listOf("com.spotify.music")),
        Known(listOf("twitter", "تویتەر", "تویتر", "ئێکس"), listOf("com.twitter.android")),
        Known(listOf("netflix", "نێتفلیکس"), listOf("com.netflix.mediaclient")),
        Known(listOf("gallery", "photos", "گەلەری", "گالەری", "وێنەکان"),
            listOf("com.google.android.apps.photos", "com.sec.android.gallery3d", "com.miui.gallery"), "gallery"),
        Known(listOf("camera", "کامێرا", "کامیرا", "کامێرە"), emptyList(), "camera"),
        Known(listOf("settings", "ڕێکخستنەکان", "ڕێکخستن", "سێتینگ", "سێتینگز", "سیتینگ"), emptyList(), "settings"),
        Known(listOf("phone", "dialer", "تەلەفۆن", "پەیوەندی", "پەیوەندییەکان"), emptyList(), "dialer"),
        Known(listOf("messages", "sms", "نامەکان", "مەسج", "مەسجەکان"), emptyList(), "messages"),
        Known(listOf("contacts", "ناوەکان", "کۆنتاکت", "کۆنتاکتەکان"), emptyList(), "contacts"),
        Known(listOf("calendar", "ڕۆژژمێر", "کالێندەر", "سالنامە"), emptyList(), "calendar"),
        Known(listOf("clock", "alarm", "کاتژمێر", "ئالارم", "سەعات"), emptyList(), "clock"),
        Known(listOf("calculator", "حاسیبە", "ژمێرەر", "حاسبە", "ماکینەی حیساب"), emptyList(), "calculator"),
        Known(listOf("browser", "وێبگەڕ", "براوزەر"), emptyList(), "browser"),
        Known(listOf("music", "مۆسیقا", "گۆرانی", "گۆرانییەکان"), emptyList(), "music"),
        Known(listOf("email", "ئیمەیڵ", "ئیمێڵ"), emptyList(), "email"),
        Known(listOf("files", "فایلەکان", "فایل"),
            listOf("com.google.android.apps.nbu.files", "com.google.android.documentsui", "com.sec.android.app.myfiles", "com.mi.android.globalFileexplorer"))
    )

    // ---------- app discovery ----------

    fun apps(): List<App> {
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return queryActivities(i)
            .map { val l = it.loadLabel(pm).toString(); App(l, it.activityInfo.packageName, norm(l)) }
            .distinctBy { it.pkg }
            .sortedBy { it.label.lowercase(Locale.ROOT) }
    }

    @Suppress("DEPRECATION")
    private fun queryActivities(i: Intent): List<ResolveInfo> =
        if (Build.VERSION.SDK_INT >= 33) pm.queryIntentActivities(i, PackageManager.ResolveInfoFlags.of(0L))
        else pm.queryIntentActivities(i, 0)

    private fun labelOf(pkg: String): String? = try {
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        null
    }

    fun installed(pkg: String): Boolean = pm.getLaunchIntentForPackage(pkg) != null

    private fun specialIntent(kind: String): Intent? = when (kind) {
        "camera" -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        "settings" -> Intent(Settings.ACTION_SETTINGS)
        "dialer" -> Intent(Intent.ACTION_DIAL)
        "clock" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
        "messages" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
        "contacts" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS)
        "calendar" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
        "calculator" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
        "browser" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
        "music" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
        "email" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
        "gallery" -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
        else -> null
    }

    fun openApp(name: String): ActResult {
        val cleaned = name.trim()
            .replace(Regex("^\\s*(ئەپی|ئەپلیکەیشنی|ئەپڵیکەیشنی|بەرنامەی|پرۆگرامی|the\\s+app|app)\\s+", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\s+(app|ئەپ)$", RegexOption.IGNORE_CASE), "")
        val q = norm(cleaned)
        if (q.isEmpty()) return ActResult("No app name given.", true)
        // «تلیگرامەکە»، «یوتیوبەکەم»: the Kurdish "the / my" ending is not part of the name
        val bare = norm(cleaned.replace(Regex("(ەکەم|ەکەت|ەکە|ەکان|یەکە|کە)$"), ""))
        val tries = listOf(q, bare).filter { it.isNotEmpty() }.distinct()

        for (t in tries) {
            val k = known.firstOrNull { kn -> kn.names.any { norm(it) == t } }
                ?: known.firstOrNull { kn -> kn.names.any { val n = norm(it); n.length >= 3 && (t.contains(n) || (t.length >= 3 && n.contains(t))) } }
            if (k != null) {
                for (p in k.pkgs) {
                    val li = pm.getLaunchIntentForPackage(p)
                    if (li != null) return launch(li, labelOf(p) ?: name)
                }
                if (k.special != null) specialIntent(k.special)?.let { return launch(it, name) }
            }
        }

        val all = apps()
        for (t in tries) {
            val best = all.firstOrNull { it.norm == t }
                ?: all.firstOrNull { t.length >= 2 && it.norm.startsWith(t) }
                ?: all.firstOrNull { t.length >= 3 && it.norm.contains(t) }
                ?: all.firstOrNull { it.norm.length >= 4 && t.contains(it.norm) }
            if (best != null) {
                val li = pm.getLaunchIntentForPackage(best.pkg)
                if (li != null) return launch(li, best.label)
            }
        }

        // by sound: «سپۆتیفای» → Spotify, a misheard «تێلێگرام» → Telegram, Kurdish names of any installed app
        val heard = Phon.best(bare.ifEmpty { q }, all) { listOf(it.label) }
        if (heard != null) {
            val li = pm.getLaunchIntentForPackage(heard.first.pkg)
            if (li != null) return launch(li, heard.first.label)
        }
        val kn = Phon.best(bare.ifEmpty { q }, known) { it.names }?.first
        if (kn != null) {
            for (p in kn.pkgs) pm.getLaunchIntentForPackage(p)?.let { return launch(it, labelOf(p) ?: name) }
            if (kn.special != null) specialIntent(kn.special)?.let { return launch(it, name) }
        }

        val k = known.firstOrNull { kn2 -> kn2.names.any { tries.contains(norm(it)) } }
        if (k != null && k.pkgs.isNotEmpty()) {
            return ActResult("\"$name\" is not installed. You may offer the Play Store page with open_url: market://details?id=${k.pkgs[0]}", true)
        }
        return ActResult("No installed app matches \"$name\". Call list_apps and choose the closest name.", true)
    }

    private fun launch(i: Intent, label: String): ActResult {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(i)
            ActResult("Opened $label.", note = "✓ $label کرایەوە")
        } catch (e: ActivityNotFoundException) {
            ActResult("Could not open $label: no app handles it.", true)
        } catch (e: SecurityException) {
            ActResult("Android did not allow opening $label.", true)
        }
    }

    fun start(i: Intent, ok: String, note: String): ActResult {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(i)
            ActResult(ok, note = note)
        } catch (e: ActivityNotFoundException) {
            ActResult("No app on this phone can do that.", true)
        } catch (e: SecurityException) {
            ActResult("Android did not allow that action.", true)
        }
    }

    // ---------- instant commands that need no internet ----------

    /**
     * «تلیگرام بکەرەوە»، «بڕۆ سەر یوتیوب»، «بچۆ ناو ئینستاگرام»، «open telegram», «go to settings»:
     * opens the app at once, with no internet and no waiting. Longer requests go to the assistant.
     */
    fun quick(text: String): ActResult? {
        val raw = quickName(text) ?: return null
        // «بڕۆ ماڵەوە»، «بڕۆ دواوە»، «چرا بکەرەوە»، «وای فای بکەرەوە»: phone commands, not app names
        if (Offline.parse(text)?.kind in NOT_APPS) return null
        val r = openApp(raw)
        return if (r.error) null else r
    }

    companion object Quick {
        /** Offline command kinds that win over an app name: keys, scrolling, torch, settings switches, volume, alarms. */
        private val NOT_APPS = setOf("key", "scroll", "torch", "settings", "vol", "say", "alarm", "timer")
        private val POLITE = Regex("^(?:تکایە|تکایه|دەتوانیت|دەتوانی|ئەتوانی|ئەتوانیت|دەکرێت|زیرەک|زیرەکی کوردی|please|hey|can you|could you)[\\s،,]+", RegexOption.IGNORE_CASE)
        private val KU_END = Regex("^(.+?)\\s*(?:بۆم\\s+)?(?:بکەرەوە|بکەوە|بکەرە|بکرێتەوە|بکەینەوە|ئۆپن\\s*بکە|ئۆپین\\s*بکە|دەکەیتەوە|بکاتەوە)(?:\\s+بۆم)?$")
        private val KU_GO = Regex("^(?:بڕۆ|برۆ|بڕو|برو|بچۆ|بچو|بڕۆرە|وەرە)\\s+(?:بۆ\\s+سەر|بۆ\\s+ناو|سەر|ناو|بۆ|لە)?\\s*(.+?)(?:\\s+(?:بکەرەوە|بکەوە))?$")
        private val EN = Regex("^(?:open|launch|start|run|go\\s+to|goto|switch\\s+to)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?$", RegexOption.IGNORE_CASE)

        /** The app name in a short "open X" sentence, or null when the sentence asks for more than that. */
        fun quickName(text: String): String? {
            var t = text.trim().trimEnd('.', '!', '؟', '?', '،')
                .replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک').replace('ة', 'ە').replace("\u200c", "")
                .replace(Regex("\\s+"), " ")
            repeat(2) { t = t.replace(POLITE, "") }
            val raw = (KU_GO.find(t) ?: KU_END.find(t) ?: EN.find(t))?.groupValues?.get(1)?.trim() ?: return null
            val words = raw.split(' ')
            // several apps or a longer request («بڕۆ تلیگرام و نامە بنێرە») go to the assistant instead
            if (raw.isEmpty() || words.size > 3 || words.any { it == "و" || it.equals("and", true) || it == "then" } || raw.contains('،') || raw.contains(',')) return null
            return raw
        }

        fun norm(s: String): String = s.lowercase(Locale.ROOT)
            .replace('ي', 'ی').replace('ى', 'ی').replace('ك', 'ک').replace('ة', 'ە')
            .replace("‌", "").replace("ـ", "")
            .replace(Regex("[\\s\\p{Punct}·،؛]+"), "")

        fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

        /** Links open_url may open: the web, and app links that only show something (nothing is sent by them). */
        val LINK_SCHEMES = setOf(
            "https", "http", "tg", "whatsapp", "instagram", "fb", "youtube", "vnd.youtube", "spotify", "snapchat",
            "viber", "twitter", "geo", "mailto", "market", "tel", "sms", "smsto"
        )
    }

    // ---------- tools offered to Claude ----------

    fun tools(): JSONArray {
        fun p(type: String, desc: String) = JSONObject().put("type", type).put("description", desc)
        fun en(vararg v: String) = JSONObject().put("type", "string").put("enum", JSONArray(v.toList()))
        fun tool(name: String, desc: String, props: JSONObject = JSONObject(), req: List<String> = emptyList()) =
            JSONObject().put("name", name).put("description", desc).put(
                "input_schema",
                JSONObject().put("type", "object").put("properties", props).put("required", JSONArray(req))
            )
        return JSONArray()
            // apps and the web
            .put(tool("open_app", "Open an installed app by its name (any language, e.g. Telegram, تلیگرام, WhatsApp, Camera, Settings, Calculator).",
                JSONObject().put("name", p("string", "App name as the user said it")), listOf("name")))
            .put(tool("list_apps", "List the names of all installed apps. Use when open_app cannot find an app."))
            .put(tool("open_url", "Open a link: a https web address, or an app link such as tg://resolve?domain=USERNAME (Telegram), https://wa.me/NUMBER (WhatsApp), instagram://user?username=NAME, geo:0,0?q=PLACE, mailto:, market://details?id=PACKAGE.",
                JSONObject().put("url", p("string", "Full link")), listOf("url")))
            .put(tool("show_search", "Open Google, YouTube or Google Maps results on the phone's screen for the user to see. (To learn something yourself, use web_search when it is available.)",
                JSONObject().put("query", p("string", "What to search for")).put("engine", en("google", "youtube", "maps")), listOf("query")))
            .put(tool("play_youtube", "Search YouTube in the YouTube app so the user can play it.",
                JSONObject().put("query", p("string", "What to play")), listOf("query")))
            .put(tool("navigate", "Start Google Maps navigation to a place.",
                JSONObject().put("destination", p("string", "Place or address")), listOf("destination")))
            // people and messages
            .put(tool("find_contact", "Search the phone's contacts by name and return their numbers. Try Kurdish and Latin spellings and relation words (دایکم، Mom) if nothing matches.",
                JSONObject().put("name", p("string", "Name or part of it")), listOf("name")))
            .put(tool("call", "Phone a number. Calls directly after the user confirms when direct calling is allowed; otherwise opens the dialer.",
                JSONObject().put("number", p("string", "Phone number")), listOf("number")))
            .put(tool("send_sms", "Send an SMS. Sends directly after the user confirms when direct SMS is allowed; otherwise opens a draft.",
                JSONObject().put("number", p("string", "Phone number")).put("text", p("string", "Message text")), listOf("number", "text")))
            .put(tool("whatsapp_message", "Send a WhatsApp message to a phone number. With send=true the app opens the chat with the text and presses Send after the user confirms. Iraqi numbers like 0750… are converted automatically.",
                JSONObject().put("number", p("string", "Phone number")).put("text", p("string", "Message text"))
                    .put("send", p("boolean", "Press Send (default true)")), listOf("number", "text")))
            .put(tool("telegram_message", "Open Telegram's chat picker with a ready text. To message a specific person on Telegram, use open_app and the screen tools instead.",
                JSONObject().put("text", p("string", "Message text")), listOf("text")))
            .put(tool("share_text", "Open the share sheet with some text.",
                JSONObject().put("text", p("string", "Text to share")), listOf("text")))
            .put(tool("read_notifications", "Read the latest notifications (new messages and alerts), newest first, numbered. Optionally only from one app.",
                JSONObject().put("app", p("string", "Optional app name, e.g. WhatsApp")).put("limit", p("integer", "How many, default 12"))))
            .put(tool("reply_notification", "Reply to a message notification marked [can reply], by its number from read_notifications. The user confirms first.",
                JSONObject().put("index", p("integer", "Number from read_notifications")).put("text", p("string", "Reply text")), listOf("index", "text")))
            .put(tool("open_notification", "Open a notification (its chat or page) by its number from read_notifications.",
                JSONObject().put("index", p("integer", "Number from read_notifications")), listOf("index")))
            // phone controls
            .put(tool("set_alarm", "Set an alarm in the clock app.",
                JSONObject().put("hour", p("integer", "0-23")).put("minute", p("integer", "0-59")).put("label", p("string", "Optional label")), listOf("hour", "minute")))
            .put(tool("set_timer", "Start a countdown timer.",
                JSONObject().put("seconds", p("integer", "Length in seconds")).put("label", p("string", "Optional label")), listOf("seconds")))
            .put(tool("open_settings", "Open a settings page.",
                JSONObject().put("page", en("main", "wifi", "bluetooth", "internet", "display", "sound", "battery", "apps", "location", "date", "language")), listOf("page")))
            .put(tool("flashlight", "Turn the flashlight on or off.",
                JSONObject().put("on", p("boolean", "true to turn on")), listOf("on")))
            .put(tool("volume", "Change the media volume.",
                JSONObject().put("action", en("up", "down", "mute", "unmute", "set")).put("level", p("integer", "0-100, only for action=set")), listOf("action")))
            .put(tool("open_camera", "Open the camera app for the user to take a photo or video themselves.",
                JSONObject().put("video", p("boolean", "true for video"))))
            .put(tool("device_info", "Battery level, charging, phone model, Android version, date and time."))
            .put(tool("media", "Control the music or video that is playing in any app.",
                JSONObject().put("action", en("play_pause", "play", "pause", "next", "previous", "stop")), listOf("action")))
            .put(tool("copy_text", "Copy text to the clipboard so the user can paste it anywhere.",
                JSONObject().put("text", p("string", "Text to copy")), listOf("text")))
            // memory
            .put(tool("remember", "Save one short lasting fact or preference about the user (in the user's language) so you know it in future chats.",
                JSONObject().put("fact", p("string", "One short sentence")), listOf("fact")))
            .put(tool("forget", "Remove saved facts that contain these words.",
                JSONObject().put("what", p("string", "Words of the fact to remove")), listOf("what")))
            // seeing and operating the screen
            .put(tool("read_screen", "Read what is on the screen now: numbered elements with their text, type, flags and @x,y centre. Use before tapping or typing in any app."))
            .put(tool("look_screen", "Take a screenshot and look at it. Use for pictures, games, maps or when read_screen is not enough."))
            .put(tool("tap", "Tap an element: by its number from the latest screen (best), by its visible text, or by screen coordinates x,y. Returns the new screen.",
                JSONObject().put("index", p("integer", "Element number")).put("text", p("string", "Visible text or label"))
                    .put("x", p("integer", "Screen x in px")).put("y", p("integer", "Screen y in px"))
                    .put("long", p("boolean", "Long press"))))
            .put(tool("type_text", "Type text into a field (replaces what is in it): the element number, or the focused field. submit=true presses the keyboard's enter/search key. Returns the new screen.",
                JSONObject().put("text", p("string", "Text to type")).put("index", p("integer", "Field number (optional)"))
                    .put("submit", p("boolean", "Press enter/search after typing")), listOf("text")))
            .put(tool("scroll", "Scroll the screen or one list. Returns the new screen.",
                JSONObject().put("direction", en("down", "up", "left", "right")).put("index", p("integer", "List number (optional)")), listOf("direction")))
            .put(tool("press", "Press a system key. Returns the new screen.",
                JSONObject().put("key", en("back", "home", "recents", "notifications", "quick_settings", "screenshot", "lock")), listOf("key")))
            .put(tool("wait", "Wait for something to load, then return the new screen.",
                JSONObject().put("seconds", p("integer", "1-8"))))
            .put(tool("ask_user", "Ask the user a yes/no question on screen (for example before an important or unclear step) and get the answer.",
                JSONObject().put("question", p("string", "Short question in Kurdish")), listOf("question")))
            .put(tool("take_photo", "Open the camera so the user takes a photo, then look at it. Use for 'what is this?' or 'read this'. Works only while this app is on screen."))
    }

    fun run(name: String, input: JSONObject): ActResult = try {
        when (name) {
            "open_app" -> openApp(input.optString("name"))
            "list_apps" -> ActResult(apps().joinToString(", ") { it.label }.take(8000))
            "open_url" -> openUrl(input.optString("url"))
            "show_search" -> {
                val q = input.optString("query")
                val url = when (input.optString("engine", "google")) {
                    "youtube" -> "https://www.youtube.com/results?search_query=" + enc(q)
                    "maps" -> "https://www.google.com/maps/search/?api=1&query=" + enc(q)
                    else -> "https://www.google.com/search?q=" + enc(q)
                }
                start(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "Opened the search for \"$q\".", "✓ گەڕان: $q")
            }
            "telegram_message" -> {
                val pkg = listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram").firstOrNull { installed(it) }
                if (pkg == null) ActResult("Telegram is not installed.", true)
                else start(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, input.optString("text")).setPackage(pkg),
                    "Telegram share screen opened; the user picks a chat.", "✓ نامەی Telegram ئامادەیە")
            }
            "share_text" -> start(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, input.optString("text")), null),
                "Share sheet opened.", "✓ هاوبەشکردن")
            "set_alarm" -> {
                val h = input.optInt("hour", -1)
                val m = input.optInt("minute", 0)
                if (h !in 0..23 || m !in 0..59) ActResult("Invalid time.", true)
                else start(Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, h).putExtra(AlarmClock.EXTRA_MINUTES, m)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, input.optString("label", "زیرەکی کوردی")),
                    "Alarm set for %02d:%02d.".format(h, m), "✓ ئالارم: %02d:%02d".format(h, m))
            }
            "set_timer" -> {
                val s = input.optInt("seconds", 0)
                if (s <= 0) ActResult("Invalid length.", true)
                else start(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, s)
                    .putExtra(AlarmClock.EXTRA_MESSAGE, input.optString("label", "زیرەکی کوردی")).putExtra(AlarmClock.EXTRA_SKIP_UI, false),
                    "Timer started for $s seconds.", "✓ کاتژمێری پێچەوانە: $s چرکە")
            }
            "open_settings" -> openSettings(input.optString("page", "main"))
            "flashlight" -> flashlight(input.optBoolean("on", true))
            "volume" -> volume(input.optString("action"), input.optInt("level", -1))
            "navigate" -> {
                val d = input.optString("destination")
                val i = Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + Uri.encode(d)))
                if (installed("com.google.android.apps.maps")) i.setPackage("com.google.android.apps.maps")
                else i.data = Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + enc(d))
                start(i, "Navigation to $d started.", "✓ ڕێنیشاندان بۆ: $d")
            }
            "play_youtube" -> {
                val q = input.optString("query")
                val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + enc(q)))
                if (installed("com.google.android.youtube")) i.setPackage("com.google.android.youtube")
                start(i, "YouTube opened with \"$q\".", "✓ YouTube: $q")
            }
            "open_camera" -> {
                val video = input.optBoolean("video", false)
                start(Intent(if (video) MediaStore.INTENT_ACTION_VIDEO_CAMERA else MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
                    "Camera opened.", "✓ کامێرا کرایەوە")
            }
            "device_info" -> deviceInfo()
            "media" -> media(input.optString("action"))
            "copy_text" -> {
                val t = input.optString("text")
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("زیرەکی کوردی", t))
                ActResult("Copied.", note = "📋 کۆپی کرا")
            }
            else -> ActResult("Unknown tool $name.", true)
        }
    } catch (e: Exception) {
        ActResult("Error: ${e.message}", true)
    }

    private fun openUrl(u: String): ActResult {
        val uri = Uri.parse(u.trim())
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return ActResult("Not a link.", true)
        if (scheme !in LINK_SCHEMES) return ActResult("This kind of link cannot be opened: $scheme.", true)
        val i = Intent(Intent.ACTION_VIEW, uri)
        val where = when (scheme) {
            "tg" -> "Telegram"
            "whatsapp" -> "WhatsApp"
            "geo" -> "نەخشە"
            "market" -> "Play Store"
            else -> uri.host ?: scheme
        }
        return start(i, "Opened $u.", "✓ کرایەوە: $where")
    }

    private fun media(action: String): ActResult {
        val code = when (action) {
            "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
            else -> return ActResult("Unknown media action.", true)
        }
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        val note = when (action) { "next" -> "⏭ دواتر"; "previous" -> "⏮ پێشوو"; "pause", "stop" -> "⏸ وەستا"; else -> "⏯ لێدان" }
        return ActResult("Media key sent: $action.", note = note)
    }

    private fun openSettings(page: String): ActResult {
        val action = when (page) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "internet" -> if (Build.VERSION.SDK_INT >= 29) Settings.Panel.ACTION_INTERNET_CONNECTIVITY else Settings.ACTION_WIRELESS_SETTINGS
            "display" -> Settings.ACTION_DISPLAY_SETTINGS
            "sound" -> Settings.ACTION_SOUND_SETTINGS
            "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "apps" -> Settings.ACTION_APPLICATION_SETTINGS
            "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "date" -> Settings.ACTION_DATE_SETTINGS
            "language" -> Settings.ACTION_LOCALE_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        return start(Intent(action), "Settings page \"$page\" opened.", "✓ ڕێکخستنەکان کرایەوە")
    }

    private fun flashlight(on: Boolean): ActResult {
        val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return ActResult("This phone has no flashlight.", true)
        cm.setTorchMode(id, on)
        return ActResult(if (on) "Flashlight on." else "Flashlight off.", note = if (on) "✓ چرا هەڵکرا" else "✓ چرا کوژایەوە")
    }

    private fun volume(action: String, level: Int): ActResult {
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val s = AudioManager.STREAM_MUSIC
        val f = AudioManager.FLAG_SHOW_UI
        when (action) {
            "up" -> am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, f)
            "down" -> am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, f)
            "mute" -> am.adjustStreamVolume(s, AudioManager.ADJUST_MUTE, f)
            "unmute" -> am.adjustStreamVolume(s, AudioManager.ADJUST_UNMUTE, f)
            "set" -> {
                if (level !in 0..100) return ActResult("Level must be 0-100.", true)
                am.setStreamVolume(s, am.getStreamMaxVolume(s) * level / 100, f)
            }
            else -> return ActResult("Unknown volume action.", true)
        }
        val pct = am.getStreamVolume(s) * 100 / maxOf(1, am.getStreamMaxVolume(s))
        return ActResult("Media volume is now $pct%.", note = "✓ دەنگ: $pct%")
    }

    private fun deviceInfo(): ActResult {
        val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val charging = bm.isCharging
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm, EEEE", Locale.ENGLISH).format(Date())
        return ActResult("Battery $level%${if (charging) ", charging" else ""}. Phone: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}. Now: $now.")
    }

}
