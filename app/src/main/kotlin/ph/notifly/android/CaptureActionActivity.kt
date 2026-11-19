package ph.notifly.android

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import ph.notifly.android.service.CaptureAction
import ph.notifly.android.service.PendingCaptureAction

/** Only immutable pending intents from our notifications can start this private activity. */
class CaptureActionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getLongExtra("captureId", 0)
        val kind = intent.getStringExtra("kind")
        if (id > 0 && kind in setOf("review", "edit", "confirm", "undo")) {
            PendingCaptureAction.staged = CaptureAction(kind!!, id, intent.getStringExtra("token"), intent.getStringExtra("nonce"))
            startActivity(Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
        }
        finish()
    }
}
