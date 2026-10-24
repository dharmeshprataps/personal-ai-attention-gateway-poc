package com.example.personalaigateway

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AdapterView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date

class MainActivity : Activity() {
    private lateinit var eventLog: LinearLayout
    private lateinit var peopleList: LinearLayout
    private lateinit var url: EditText
    private lateinit var token: EditText
    private lateinit var instagramQueueUrl: EditText
    private lateinit var gate: CheckBox
    private lateinit var mode: Spinner
    private lateinit var autoReply: CheckBox
    private lateinit var calendarAware: CheckBox
    private lateinit var quietEnabled: CheckBox
    private lateinit var quietStart: EditText
    private lateinit var quietEnd: EditText
    private lateinit var summaryTime: EditText
    private lateinit var modeReply: EditText
    private lateinit var groupRule: Spinner
    private val appRuleSpinners = mutableMapOf<String, Spinner>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 40, 40, 60) }

        layout.addView(heading("Personal AI Attention", 24f))
        layout.addView(label("Choose who can interrupt you, how messages are handled, and when the assistant should stay quiet."))

        layout.addView(heading("Connection", 20f))
        url = EditText(this).apply {
            hint = "Gateway URL, e.g. https://abc.ngrok.app"; setText(PocConfig.baseUrl(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        token = EditText(this).apply {
            hint = "Gateway API token"; setText(PocConfig.token(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        gate = CheckBox(this).apply { text = "Enable AI gate mode"; isChecked = PocConfig.gateMode(this@MainActivity) }
        layout.addView(url); layout.addView(token); layout.addView(gate)

        layout.addView(heading("Instagram Media Queue", 20f))
        layout.addView(label("Paste your private Instagram Queue page URL once. Instagram links can then be sent here from Android's Share menu."))
        instagramQueueUrl = EditText(this).apply {
            hint = "https://dharmeshprataps.world/instagram/..."
            setText(PocConfig.instagramQueueUrl(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        layout.addView(instagramQueueUrl)
        layout.addView(Button(this).apply {
            text = "Save Instagram Queue URL"
            setOnClickListener {
                val value = instagramQueueUrl.text.toString().trim()
                if (!value.startsWith("https://")) Toast.makeText(this@MainActivity, "Enter the private https queue URL", Toast.LENGTH_SHORT).show()
                else { PocConfig.saveInstagramQueueUrl(this@MainActivity, value); Toast.makeText(this@MainActivity, "Instagram Queue URL saved", Toast.LENGTH_SHORT).show() }
            }
        })

        layout.addView(heading("Current mode", 20f))
        mode = enumSpinner(AttentionMode.entries.map { it.label }, PocConfig.mode(this).ordinal)
        layout.addView(mode)
        modeReply = EditText(this).apply {
            hint = "Automatic reply for this mode"; minLines = 3; maxLines = 6
            setText(PocConfig.replyFor(this@MainActivity, PocConfig.mode(this@MainActivity)))
        }
        layout.addView(modeReply)
        mode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                modeReply.setText(PocConfig.replyFor(this@MainActivity, AttentionMode.entries[position]))
            }
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        autoReply = CheckBox(this).apply {
            text = "Enable automatic replies (turn this off to never send replies)"
            isChecked = PocConfig.autoReplyEnabled(this@MainActivity)
        }
        calendarAware = CheckBox(this).apply { text = "Use Meeting mode during busy calendar events"; isChecked = PocConfig.calendarAware(this@MainActivity) }
        quietEnabled = CheckBox(this).apply { text = "Use Sleeping mode during quiet hours"; isChecked = PocConfig.quietEnabled(this@MainActivity) }
        layout.addView(autoReply); layout.addView(calendarAware); layout.addView(quietEnabled)

        val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        quietStart = timeField("Quiet start", PocConfig.quietStart(this))
        quietEnd = timeField("Quiet end", PocConfig.quietEnd(this))
        summaryTime = timeField("Summary", PocConfig.summaryTime(this))
        times.addView(quietStart, weighted()); times.addView(quietEnd, weighted()); times.addView(summaryTime, weighted())
        layout.addView(times)
        layout.addView(Button(this).apply {
            text = "Allow calendar awareness"
            setOnClickListener {
                if (checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), REQUEST_READ_CALENDAR)
                } else Toast.makeText(this@MainActivity, "Calendar access already granted", Toast.LENGTH_SHORT).show()
            }
        })

        layout.addView(heading("People rules", 20f))
        layout.addView(label("Always interrupt, ask/let AI judge, silently defer, or mute each person."))
        layout.addView(Button(this).apply { text = "Add person from contacts"; setOnClickListener { requestContactPicker() } })
        peopleList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layout.addView(peopleList)

        layout.addView(heading("Group and app rules", 20f))
        layout.addView(label("Group chats default to silent defer for safety. App rules are applied before AI judgment."))
        layout.addView(label("Group chats"))
        groupRule = ruleSpinner(PocConfig.groupRule(this))
        layout.addView(groupRule)
        PocConfig.supportedApps.forEach { (packageName, displayName) ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(label(displayName).apply { layoutParams = weighted() })
            val spinner = ruleSpinner(PocConfig.appRule(this, packageName))
            appRuleSpinners[packageName] = spinner
            row.addView(spinner, weighted())
            layout.addView(row)
        }

        layout.addView(Button(this).apply {
            text = "Save all settings"
            setOnClickListener { saveAll() }
        })
        layout.addView(Button(this).apply {
            text = "Grant notification listener access"
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        })
        if (Build.VERSION.SDK_INT >= 33) layout.addView(Button(this).apply {
            text = "Allow Personal AI notifications"
            setOnClickListener {
                if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
            }
        })

        layout.addView(heading("Decision review and learning", 20f))
        layout.addView(label("Correct a decision below. After two matching corrections for a sender, that preference is applied automatically. Notification content stays on this phone."))
        val logControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        logControls.addView(Button(this).apply { text = "Refresh"; setOnClickListener { refreshEventLog() } })
        logControls.addView(Button(this).apply {
            text = "Clear history"
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity).setTitle("Clear event history?").setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ -> EventLogStore.clear(this@MainActivity); refreshEventLog() }.show()
            }
        })
        layout.addView(logControls)
        eventLog = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        layout.addView(eventLog)

        setContentView(ScrollView(this).apply { addView(layout) })
        refreshPeople(); refreshEventLog(); SummaryScheduler.schedule(this)
    }

    override fun onResume() {
        super.onResume()
        if (::peopleList.isInitialized) refreshPeople()
        if (::eventLog.isInitialized) refreshEventLog()
    }

    private fun saveAll() {
        val selectedMode = AttentionMode.entries[mode.selectedItemPosition]
        PocConfig.save(
            this, url.text.toString(), token.text.toString(), gate.isChecked,
            selectedMode, autoReply.isChecked, calendarAware.isChecked, quietEnabled.isChecked,
            quietStart.text.toString(), quietEnd.text.toString(), summaryTime.text.toString(),
            RoutingRule.entries[groupRule.selectedItemPosition], modeReply.text.toString(),
            appRuleSpinners.mapValues { RoutingRule.entries[it.value.selectedItemPosition] }
        )
        SummaryScheduler.schedule(this)
        Toast.makeText(this, "Settings saved", Toast.LENGTH_SHORT).show()
    }

    private fun refreshPeople() {
        peopleList.removeAllViews()
        val people = PocConfig.personPolicies(this)
        if (people.isEmpty()) { peopleList.addView(label("No people rules yet.")); return }
        people.forEach { person ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 8, 0, 8) }
            row.addView(label(person.name).apply { textSize = 16f })
            val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val spinner = ruleSpinner(person.rule)
            controls.addView(spinner, weighted())
            controls.addView(Button(this).apply {
                text = "Apply"
                setOnClickListener {
                    PocConfig.upsertPerson(this@MainActivity, person.copy(rule = RoutingRule.entries[spinner.selectedItemPosition]))
                    Toast.makeText(this@MainActivity, "Rule updated", Toast.LENGTH_SHORT).show()
                }
            })
            controls.addView(Button(this).apply { text = "Remove"; setOnClickListener { PocConfig.removePerson(this@MainActivity, person.name); refreshPeople() } })
            row.addView(controls); peopleList.addView(row)
        }
    }

    private fun refreshEventLog() {
        eventLog.removeAllViews()
        val events = EventLogStore.recent(this).take(50)
        if (events.isEmpty()) { eventLog.addView(label("No captured events yet.")); return }
        events.forEach { event ->
            val sender = event.optString("sender").ifBlank { "Unknown sender" }
            val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(event.optLong("capturedAt")))
            val action = event.optString("action", "PENDING")
            val corrected = event.optString("correctedAction").takeIf { it.isNotBlank() }
            val card = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 14, 0, 14) }
            card.addView(label(buildString {
                append("$time • $action • $sender\n")
                append(event.optString("preview").ifBlank { "No preview" })
                event.optString("detail").takeIf { it.isNotBlank() }?.let { append("\n$it") }
                corrected?.let { append("\nCorrected to: $it") }
            }).apply { setTextIsSelectable(true) })
            val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            controls.addView(Button(this).apply { text = "Correct"; setOnClickListener { showCorrection(event.optString("id")) } })
            if (sender != "Unknown sender") {
                controls.addView(Button(this).apply {
                    text = "Always allow"; setOnClickListener { setSenderRule(sender, RoutingRule.ALWAYS_INTERRUPT) }
                })
                controls.addView(Button(this).apply {
                    text = "Mute"; setOnClickListener { setSenderRule(sender, RoutingRule.MUTE) }
                })
            }
            card.addView(controls); eventLog.addView(card)
        }
    }

    private fun showCorrection(id: String) {
        val actions = arrayOf("INTERRUPT", "DEFER", "DROP", "AUTO_HANDLE")
        AlertDialog.Builder(this).setTitle("What should it have done?").setItems(actions) { _, which ->
            EventLogStore.correct(this, id, actions[which]); refreshEventLog()
        }.show()
    }

    private fun setSenderRule(sender: String, rule: RoutingRule) {
        val existing = PocConfig.personPolicy(this, sender)
        PocConfig.upsertPerson(this, PersonPolicy(sender, existing?.phone.orEmpty(), rule))
        refreshPeople()
    }

    @Deprecated("Platform contact picker keeps this POC dependency-free")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_CONTACT || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        var name = ""
        var contactId = ""
        contentResolver.query(uri, arrayOf(ContactsContract.Contacts._ID, ContactsContract.Contacts.DISPLAY_NAME_PRIMARY), null, null, null)?.use {
            if (it.moveToFirst()) { contactId = it.getString(0); name = it.getString(1).orEmpty() }
        }
        var phone = ""
        if (contactId.isNotBlank()) contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID}=?", arrayOf(contactId), null
        )?.use { if (it.moveToFirst()) phone = it.getString(0).orEmpty() }
        if (name.isBlank()) Toast.makeText(this, "Could not read that contact", Toast.LENGTH_SHORT).show()
        else { PocConfig.upsertPerson(this, PersonPolicy(name, phone)); refreshPeople() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_READ_CONTACTS && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) openContactPicker()
    }

    private fun requestContactPicker() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST_READ_CONTACTS)
        else openContactPicker()
    }

    @Suppress("DEPRECATION")
    private fun openContactPicker() = startActivityForResult(Intent(Intent.ACTION_PICK, ContactsContract.Contacts.CONTENT_URI), REQUEST_PICK_CONTACT)
    private fun ruleSpinner(rule: RoutingRule) = enumSpinner(RoutingRule.entries.map { it.label }, rule.ordinal)
    private fun enumSpinner(values: List<String>, selected: Int) = Spinner(this).apply {
        adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, values); setSelection(selected)
    }
    private fun timeField(hintText: String, value: String) = EditText(this).apply { hint = hintText; setText(value); inputType = InputType.TYPE_CLASS_DATETIME }
    private fun heading(value: String, size: Float) = TextView(this).apply { text = value; textSize = size; setPadding(0, 28, 0, 8) }
    private fun label(value: String) = TextView(this).apply { text = value; setPadding(0, 4, 8, 4) }
    private fun weighted() = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

    companion object {
        private const val REQUEST_PICK_CONTACT = 1001
        private const val REQUEST_READ_CONTACTS = 1002
        private const val REQUEST_READ_CALENDAR = 1003
    }
}
