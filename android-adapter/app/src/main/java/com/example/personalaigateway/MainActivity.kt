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
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date

class MainActivity : Activity() {
    private lateinit var eventLog: TextView
    private lateinit var priorityPeopleList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        layout.addView(TextView(this).apply {
            text = "Personal AI Attention — POC"
            textSize = 22f
        })
        layout.addView(TextView(this).apply {
            text = "Silence the source apps first. In Gate mode, notifications are captured and evaluated by the configured attention gateway."
        })

        val url = EditText(this).apply {
            hint = "Gateway URL, e.g. https://abc.ngrok.app"
            setText(PocConfig.baseUrl(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        layout.addView(url)

        val token = EditText(this).apply {
            hint = "Gateway API token"
            setText(PocConfig.token(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        layout.addView(token)

        val gate = CheckBox(this).apply {
            text = "Enable AI gate mode"
            isChecked = PocConfig.gateMode(this@MainActivity)
        }
        layout.addView(gate)

        layout.addView(TextView(this).apply {
            text = "Priority people"
            textSize = 20f
            setPadding(0, 40, 0, 8)
        })
        layout.addView(TextView(this).apply {
            text = "Messages from these contacts interrupt immediately. Other people receive the busy reply once every 30 minutes. If they reply with Urgent, their next message interrupts you."
        })
        layout.addView(TextView(this).apply {
            text = "Automatic reply:\n${PocConfig.BUSY_REPLY}"
            setPadding(0, 12, 0, 12)
        })

        layout.addView(Button(this).apply {
            text = "Add person from contacts"
            setOnClickListener { requestContactPicker() }
        })
        priorityPeopleList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        layout.addView(priorityPeopleList)
        refreshPriorityPeople()

        layout.addView(Button(this).apply {
            text = "Save POC settings"
            setOnClickListener {
                PocConfig.save(this@MainActivity, url.text.toString(), token.text.toString(), gate.isChecked)
                Toast.makeText(this@MainActivity, "Saved", Toast.LENGTH_SHORT).show()
            }
        })

        layout.addView(Button(this).apply {
            text = "Grant notification listener access"
            setOnClickListener { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        })

        if (Build.VERSION.SDK_INT >= 33) {
            layout.addView(Button(this).apply {
                text = "Allow Personal AI to alert me"
                setOnClickListener {
                    if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
                    } else {
                        Toast.makeText(this@MainActivity, "Notification permission already granted", Toast.LENGTH_SHORT).show()
                    }
                }
            })
        }

        layout.addView(TextView(this).apply {
            text = "Leave Gate mode OFF until the gateway is reachable. If the AI path fails after gating begins, the app re-alerts the captured notification as a fail-open fallback."
        })

        layout.addView(TextView(this).apply {
            text = "Recent captured events"
            textSize = 20f
            setPadding(0, 40, 0, 12)
        })

        val logControls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        logControls.addView(Button(this).apply {
            text = "Refresh log"
            setOnClickListener { refreshEventLog() }
        })
        logControls.addView(Button(this).apply {
            text = "Clear log"
            setOnClickListener {
                AlertDialog.Builder(this@MainActivity)
                    .setTitle("Clear event history?")
                    .setMessage("This removes the locally stored event log from this phone.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Clear") { _, _ ->
                        EventLogStore.clear(this@MainActivity)
                        refreshEventLog()
                    }
                    .show()
            }
        })
        layout.addView(logControls)

        eventLog = TextView(this).apply {
            textSize = 14f
            setTextIsSelectable(true)
            setPadding(0, 12, 0, 32)
        }
        layout.addView(eventLog)

        setContentView(ScrollView(this).apply { addView(layout) })
        refreshEventLog()
    }

    override fun onResume() {
        super.onResume()
        if (::priorityPeopleList.isInitialized) refreshPriorityPeople()
        if (::eventLog.isInitialized) refreshEventLog()
    }

    @Deprecated("Uses the platform contact picker for this dependency-free POC")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK_CONTACT || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val displayName = contentResolver.query(
            uri,
            arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY),
            null,
            null,
            null
        )?.use { cursor ->
            if (!cursor.moveToFirst()) null else cursor.getString(0)
        }
        if (displayName.isNullOrBlank()) {
            Toast.makeText(this, "Could not read that contact", Toast.LENGTH_SHORT).show()
            return
        }
        PocConfig.addPriorityPerson(this, displayName)
        refreshPriorityPeople()
        Toast.makeText(this, "$displayName added", Toast.LENGTH_SHORT).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_READ_CONTACTS && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            openContactPicker()
        }
    }

    private fun requestContactPicker() {
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQUEST_READ_CONTACTS)
        } else {
            openContactPicker()
        }
    }

    @Suppress("DEPRECATION")
    private fun openContactPicker() {
        startActivityForResult(
            Intent(Intent.ACTION_PICK, ContactsContract.Contacts.CONTENT_URI),
            REQUEST_PICK_CONTACT
        )
    }

    private fun refreshPriorityPeople() {
        priorityPeopleList.removeAllViews()
        val people = PocConfig.priorityPeople(this).sortedBy { it.lowercase() }
        if (people.isEmpty()) {
            priorityPeopleList.addView(TextView(this).apply { text = "No priority people selected." })
            return
        }
        people.forEach { person ->
            priorityPeopleList.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(TextView(this@MainActivity).apply {
                    text = person
                    textSize = 16f
                    setPadding(0, 12, 20, 12)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                addView(Button(this@MainActivity).apply {
                    text = "Remove"
                    setOnClickListener {
                        PocConfig.removePriorityPerson(this@MainActivity, person)
                        refreshPriorityPeople()
                    }
                })
            })
        }
    }

    private fun refreshEventLog() {
        val events = EventLogStore.recent(this)
        eventLog.text = if (events.isEmpty()) {
            "No captured events yet."
        } else {
            events.joinToString("\n\n") { event ->
                val time = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
                    .format(Date(event.optLong("capturedAt")))
                val source = event.optString("packageName")
                val sender = event.optString("sender").ifBlank { "Unknown sender" }
                val preview = event.optString("preview").ifBlank { "No preview" }
                val action = event.optString("action", "PENDING")
                val status = event.optString("status", "CAPTURED")
                val eventId = event.optString("eventId").ifBlank { "not assigned" }
                val detail = event.optString("detail").takeIf { it.isNotBlank() }
                buildString {
                    append("$time  •  $action / $status\n")
                    append("$sender  •  $source\n")
                    append("$preview\n")
                    append("Event: $eventId")
                    if (detail != null) append("\n$detail")
                }
            }
        }
    }

    companion object {
        private const val REQUEST_PICK_CONTACT = 1001
        private const val REQUEST_READ_CONTACTS = 1002
    }
}
