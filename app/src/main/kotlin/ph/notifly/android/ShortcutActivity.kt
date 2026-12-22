package ph.notifly.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** Android clears the task a static shortcut opens. Forwarding from this separate task keeps [MainActivity]'s unsaved forms. */
class ShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_ROUTE, intent.getStringExtra(MainActivity.EXTRA_ROUTE))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        finish()
    }
}
