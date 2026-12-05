package com.voicecontacts.app

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale

class MainActivity : Activity(), TextToSpeech.OnInitListener {

    private val reqSpeech = 1
    private val reqContacts = 2

    // If the best match scores at least this much, the contact opens by itself.
    private val autoOpenScore = 0.6

    private var contacts: List<Contact> = emptyList()
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var statusText: TextView
    private lateinit var choicesBox: LinearLayout

    private val blue = Color.parseColor("#0B57D0")
    private val dark = Color.parseColor("#111111")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildScreen())
        tts = TextToSpeech(this, this)

        if (hasContactsPermission()) loadContacts() else askForContacts()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        tts?.shutdown()
        super.onDestroy()
    }

    // ---------------- Screen ----------------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun buildScreen(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(32), dp(20), dp(32))
            setBackgroundColor(Color.WHITE)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        root.addView(TextView(this).apply {
            text = "دوّر بصوتك"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(dark)
            gravity = Gravity.CENTER
        })

        val micSize = dp(240)
        val mic = TextView(this).apply {
            text = "🎤\nدوس واتكلم"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(blue)
            }
            contentDescription = "دوس هنا وقول اسم الشخص"
            isClickable = true
            setOnClickListener { startListening() }
        }
        root.addView(mic, LinearLayout.LayoutParams(micSize, micSize).apply {
            topMargin = dp(36)
            bottomMargin = dp(28)
        })

        statusText = TextView(this).apply {
            text = "استنى ثانية..."
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTextColor(dark)
            gravity = Gravity.CENTER
        }
        root.addView(statusText)

        choicesBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        root.addView(choicesBox, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(20) })

        return ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(Color.WHITE)
            addView(root)
        }
    }

    private fun bigChoiceButton(label: String, onTap: () -> Unit): View =
        TextView(this).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(dark)
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(20), dp(16), dp(20))
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#E8F0FE"))
                setStroke(dp(3), blue)
            }
            isClickable = true
            setOnClickListener { onTap() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }

    private fun showStatus(text: String, speakIt: Boolean = false) {
        statusText.text = text
        if (speakIt) speak(text)
    }

    // ---------------- Contacts ----------------

    private fun hasContactsPermission() =
        checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun askForContacts() {
        showStatus("التطبيق محتاج يشوف الأسماء اللي عندك.\nدوس \"سماح\"")
        requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), reqContacts)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != reqContacts) return
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            loadContacts()
        } else {
            showStatus("من غير إذن جهات الاتصال التطبيق مش هيقدر يشتغل.\nدوس على الزرار عشان تسمح.")
        }
    }

    private fun loadContacts() {
        Thread {
            val list = mutableListOf<Contact>()
            val projection = arrayOf(
                ContactsContract.Contacts._ID,
                ContactsContract.Contacts.LOOKUP_KEY,
                ContactsContract.Contacts.DISPLAY_NAME_PRIMARY
            )
            try {
                contentResolver.query(
                    ContactsContract.Contacts.CONTENT_URI, projection,
                    "${ContactsContract.Contacts.HAS_PHONE_NUMBER} = 1", null, null
                )?.use { cur ->
                    val iId = cur.getColumnIndexOrThrow(ContactsContract.Contacts._ID)
                    val iKey = cur.getColumnIndexOrThrow(ContactsContract.Contacts.LOOKUP_KEY)
                    val iName = cur.getColumnIndexOrThrow(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
                    while (cur.moveToNext()) {
                        val name = cur.getString(iName)
                        if (!name.isNullOrBlank()) {
                            list.add(Contact(cur.getLong(iId), cur.getString(iKey) ?: "", name))
                        }
                    }
                }
            } catch (e: Exception) {
                // Leave the list empty; the message below explains it.
            }
            runOnUiThread {
                contacts = list
                if (list.isEmpty()) showStatus("مفيش أرقام متسجلة على الموبايل.")
                else showStatus("جاهز ✔\nدوس على الزرار وقول الاسم")
            }
        }.start()
    }

    private fun openContact(contact: Contact) {
        handler.removeCallbacksAndMessages(null)
        val uri = ContactsContract.Contacts.getLookupUri(contact.id, contact.lookupKey)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (e: ActivityNotFoundException) {
            showStatus("مش قادر أفتح جهات الاتصال.", speakIt = true)
        }
    }

    // ---------------- Voice ----------------

    private fun startListening() {
        if (!hasContactsPermission()) { askForContacts(); return }
        handler.removeCallbacksAndMessages(null)
        tts?.stop()
        choicesBox.removeAllViews()

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "قول اسم الشخص")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, reqSpeech)
        } catch (e: ActivityNotFoundException) {
            showStatus("الموبايل محتاج تطبيق Google عشان يفهم الكلام.\nنزّله من Play Store.", speakIt = true)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != reqSpeech) return
        if (resultCode != RESULT_OK) {
            showStatus("مسمعتش حاجة.\nدوس على الزرار وجرب تاني.")
            return
        }
        val heard = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty()
        handleHeard(heard)
    }

    private fun handleHeard(heard: List<String>) {
        if (heard.isEmpty()) {
            showStatus("مسمعتش حاجة، جرب تاني.", speakIt = true)
            return
        }
        val matches = NameMatcher.rank(heard, contacts)
        if (matches.isEmpty()) {
            showStatus("ملقيتش حد بالاسم ده.\nجرب تاني.", speakIt = true)
            return
        }

        val best = matches[0]
        if (best.score >= autoOpenScore) {
            showStatus("لقيت:\n${best.contact.name}")
            speak("لقيت ${best.contact.name}")
            // Give the voice time to say the name, then open the contact.
            handler.postDelayed({ openContact(best.contact) }, 1800)
            val others = matches.drop(1)
            if (others.isNotEmpty()) addChoices("لو مش ده، اختار:", others)
        } else {
            showStatus("مش متأكد.\nاختار من دول:")
            speak("مش متأكد. اختار من الأسامي اللي ظاهرة")
            addChoices(null, matches)
        }
    }

    private fun addChoices(title: String?, list: List<Match>) {
        if (title != null) {
            choicesBox.addView(TextView(this).apply {
                text = title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                setTextColor(dark)
                gravity = Gravity.CENTER
            })
        }
        for (m in list) {
            choicesBox.addView(bigChoiceButton(m.contact.name) {
                // Say the name out loud first, for people who can't read it.
                handler.removeCallbacksAndMessages(null)
                speak(m.contact.name)
                handler.postDelayed({ openContact(m.contact) }, 1400)
            })
        }
    }

    // ---------------- Speaking ----------------

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val engine = tts ?: return
        var r = engine.setLanguage(Locale("ar", "EG"))
        if (r < TextToSpeech.LANG_AVAILABLE) r = engine.setLanguage(Locale("ar"))
        ttsReady = r >= TextToSpeech.LANG_AVAILABLE
        engine.setSpeechRate(0.9f)
    }

    private fun speak(text: String) {
        if (ttsReady) tts?.speak(text.replace("\n", " "), TextToSpeech.QUEUE_FLUSH, null, "msg")
    }
}
