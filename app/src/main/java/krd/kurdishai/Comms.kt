package krd.kurdishai

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telephony.SmsManager
import android.view.accessibility.AccessibilityNodeInfo

/** Contacts, calls, SMS and WhatsApp. Runs on the agent thread. */
object Comms {

    fun granted(ctx: Context, permission: String): Boolean =
        ctx.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    // ---------------------------------------------------------------- contacts

    /** Contacts that match a name: exact or partial matches, or similar names when [close] is true. */
    class Search(val hits: List<Pair<String, List<String>>>, val close: Boolean)

    /** null when the contacts permission is off. */
    fun searchContacts(ctx: Context, name: String): Search? {
        if (!granted(ctx, Manifest.permission.READ_CONTACTS)) return null
        val q = Actions.norm(name)
        if (q.isEmpty()) return Search(emptyList(), false)
        val all = LinkedHashMap<String, MutableList<String>>()
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val cols = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        ctx.contentResolver.query(uri, cols, null, null, null)?.use { c ->
            val ni = c.getColumnIndex(cols[0])
            val pi = c.getColumnIndex(cols[1])
            if (ni < 0 || pi < 0) return@use
            while (c.moveToNext()) {
                val n = c.getString(ni) ?: continue
                val num = c.getString(pi) ?: continue
                val list = all.getOrPut(n) { mutableListOf() }
                if (list.none { digits(it) == digits(num) }) list.add(num)
            }
        }
        val names = all.keys.toList()
        var hits = names.filter { Actions.norm(it) == q }
        if (hits.isEmpty()) hits = names.filter { val n = Actions.norm(it); n.contains(q) || (n.length >= 3 && q.contains(n)) }
        val close = hits.isEmpty()
        if (close) {
            hits = names.map { it to distance(Actions.norm(it), q) }
                .filter { it.second <= maxOf(2, q.length / 3) }
                .sortedBy { it.second }
                .take(5)
                .map { it.first }
        }
        return Search(hits.take(10).map { it to all[it].orEmpty() }, close)
    }

    fun findContact(ctx: Context, name: String): ActResult {
        val s = searchContacts(ctx, name) ?: return ActResult(
            "Contacts permission is off. Tell the user to allow it in ⚙ → ڕێگەپێدانەکان, or ask for the number.",
            true, note = "⚠ ڕێگەی ناوەکان نەدراوە"
        )
        if (Actions.norm(name).isEmpty()) return ActResult("No name given.", true)
        if (s.hits.isEmpty()) {
            return ActResult("No contact matches \"$name\". Try another spelling (Kurdish or Latin letters) or ask the user for the number.", true)
        }
        val sb = StringBuilder(if (s.close) "No exact match. Similar names:\n" else "Matches:\n")
        s.hits.forEach { (n, nums) -> sb.append("- ").append(n).append(": ").append(nums.joinToString(", ")).append('\n') }
        return ActResult(sb.toString())
    }

    private fun digits(s: String) = s.filter { it.isDigit() }.takeLast(9)

    /** Edit distance between two short strings. */
    fun distance(a: String, b: String): Int {
        if (a == b) return 0
        if (a.isEmpty()) return b.length
        if (b.isEmpty()) return a.length
        var prev = IntArray(b.length + 1) { it }
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            cur[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                cur[j] = minOf(cur[j - 1] + 1, prev[j] + 1, prev[j - 1] + cost)
            }
            val t = prev; prev = cur; cur = t
        }
        return prev[b.length]
    }

    /** Phone number in international digits for WhatsApp: +964…, 00964… and Iraqi 07… all become 964…. */
    fun international(number: String): String {
        val raw = number.trim()
        var d = raw.filter { it.isDigit() }
        if (d.startsWith("00")) d = d.substring(2)
        else if (!raw.startsWith("+") && d.length == 11 && d.startsWith("07")) d = "964" + d.substring(1)
        return d
    }

    // ---------------------------------------------------------------- calls and SMS

    fun call(a: Actions, number: String): ActResult {
        val n = number.trim()
        if (n.filter { it.isDigit() }.length < 3) return ActResult("No phone number. Use find_contact first or ask the user.", true)
        val tel = Uri.parse("tel:" + Uri.encode(n))
        if (granted(a.ctx, Manifest.permission.CALL_PHONE)) {
            if (!Agent.allow("پەیوەندی بکەم بە $n؟")) return Agent.declined()
            return Agent.onMain { a.start(Intent(Intent.ACTION_CALL, tel), "Calling $n now.", "📞 پەیوەندی بە $n") }
        }
        return Agent.onMain {
            a.start(Intent(Intent.ACTION_DIAL, tel), "The dialer is open with $n; the user presses call (direct calling is off in ⚙ → ڕێگەپێدانەکان).", "✓ ژمارە ئامادەیە: $n")
        }
    }

    @Suppress("DEPRECATION")
    fun sms(a: Actions, number: String, text: String): ActResult {
        val n = number.trim()
        if (text.isBlank()) return ActResult("No message text.", true)
        if (n.isNotEmpty() && granted(a.ctx, Manifest.permission.SEND_SMS)) {
            if (!Agent.allow("SMS بنێرم بۆ $n؟\n«$text»")) return Agent.declined()
            return try {
                val sm: SmsManager = if (Build.VERSION.SDK_INT >= 31) a.ctx.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
                sm.sendMultipartTextMessage(n, null, sm.divideMessage(text), null, null)
                ActResult("SMS sent to $n.", note = "✓ SMS نێردرا بۆ $n")
            } catch (e: Exception) {
                ActResult("Sending the SMS failed: ${e.message}", true)
            }
        }
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(n))).putExtra("sms_body", text)
        return Agent.onMain { a.start(i, "SMS draft opened; the user presses send (direct SMS is off in ⚙ → ڕێگەپێدانەکان).", "✓ نامەی SMS ئامادەیە") }
    }

    // ---------------------------------------------------------------- Telegram

    private val TG_PKGS = listOf("org.telegram.messenger", "org.telegram.messenger.web", "org.thunderdog.challegram", "org.telegram.plus")
    private val MSG_HINT = Regex("(message|پەیام|نامە|رسالة|پیام|сообщение|mesaj)", RegexOption.IGNORE_CASE)
    private val SEND_DESC = Regex("^(send|ناردن|بنێرە|إرسال|ارسال|ارسال پیام|отправить|gönder)$", RegexOption.IGNORE_CASE)

    /** Opens the person's Telegram chat by phone number, types the text and (after the user confirms) sends it. */
    fun telegram(a: Actions, number: String, who: String, text: String): ActResult {
        if (text.isBlank()) return ActResult("No message text.", true)
        val pkg = TG_PKGS.firstOrNull { a.installed(it) } ?: return ActResult("Telegram is not installed.", true)
        val d = international(number)
        if (d.length < 6) return ActResult("No phone number.", true)
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?phone=$d")).setPackage(pkg)
        val opened = Agent.onMain { a.start(i, "Telegram opened.", "✓ تلیگرام کرایەوە") }
        if (opened.error) return opened
        val svc = AgentService.instance ?: return ActResult("Telegram opened. Screen control is off, so the user types and sends.", true)
        val field = svc.waitFor(9_000) { n ->
            n.isEditable && (n.packageName?.toString()?.startsWith(pkg.substringBefore(".messenger")) == true) &&
                MSG_HINT.containsMatchIn(listOfNotNull(n.hintText?.toString(), n.text?.toString()).joinToString(" "))
        } ?: return ActResult("The chat did not open (this number may not be on Telegram).", true)
        if (!svc.setText(field, text)) return ActResult("Could not type in Telegram.", true)
        Agent.sleep(600)
        val send = svc.waitFor(4_000) { n -> SEND_DESC.matches(n.contentDescription?.toString()?.trim().orEmpty()) }
            ?: return ActResult("The text is typed in the chat, but the send button was not found; the user presses send.", false, note = "✓ نامەی تلیگرام ئامادەیە")
        if (!Agent.allow("نامەکە بە تلیگرام بنێرم بۆ $who؟\n«$text»")) return Agent.declined()
        val ok = svc.click(send)
        Agent.sleep(800)
        return if (ok) ActResult("Sent on Telegram.", note = "✓ نامەی تلیگرام نێردرا") else ActResult("Pressing send did not work.", true)
    }

    // ---------------------------------------------------------------- WhatsApp

    fun whatsapp(a: Actions, number: String, text: String, send: Boolean): ActResult {
        if (text.isBlank()) return ActResult("No message text.", true)
        val d = international(number)
        val pkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { a.installed(it) }
            ?: return ActResult("WhatsApp is not installed.", true)
        val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/" + d + "?text=" + Actions.enc(text))).setPackage(pkg)
        val opened = Agent.onMain { a.start(i, "WhatsApp opened with the message typed.", "✓ واتساپ کرایەوە") }
        if (opened.error) return opened
        val svc = AgentService.instance
        if (!send || d.length < 6 || svc == null) {
            val why = if (svc == null) " Screen control is off, so the user presses send." else " The user picks the chat and presses send."
            return ActResult(opened.text + why, note = "✓ نامەی واتساپ ئامادەیە")
        }
        val btn = svc.waitFor(12_000) { n ->
            val id = n.viewIdResourceName.orEmpty()
            id.startsWith("com.whatsapp") && id.endsWith(":id/send")
        } ?: return ActResult("WhatsApp opened, but its send button did not appear (maybe the number has no WhatsApp). Call read_screen to see what happened.", true)
        if (!Agent.allow("نامەکە بە واتساپ بنێرم؟\n«$text»")) return Agent.declined()
        val ok = btn.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        Agent.sleep(900)
        return if (ok) ActResult("Sent on WhatsApp.", note = "✓ نامەی واتساپ نێردرا")
        else ActResult("Pressing send did not work. Call read_screen.", true)
    }
}
