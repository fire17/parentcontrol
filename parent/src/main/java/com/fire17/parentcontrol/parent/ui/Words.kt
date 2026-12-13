package com.fire17.parentcontrol.parent.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.fire17.parentcontrol.core.Mode
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.ContactsEdit
import com.fire17.parentcontrol.parent.logic.HealthIssue
import com.fire17.parentcontrol.parent.logic.Impact
import com.fire17.parentcontrol.parent.logic.ModeWarning
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.Notice
import com.fire17.parentcontrol.parent.logic.PairFailure
import com.fire17.parentcontrol.parent.logic.PinInput
import com.fire17.parentcontrol.parent.logic.PolicyDraft
import java.text.DateFormat
import java.util.Date

/** Every enum the logic returns, in plain words from resources (he + en). Exhaustive `when`s. */
object Words {
    fun mode(m: Mode): Int = when (m) {
        Mode.FULL -> R.string.mode_FULL
        Mode.PARTIAL -> R.string.mode_PARTIAL
        Mode.LIMITED -> R.string.mode_LIMITED
    }

    fun modeDesc(m: Mode): Int = when (m) {
        Mode.FULL -> R.string.mode_desc_FULL
        Mode.PARTIAL -> R.string.mode_desc_PARTIAL
        Mode.LIMITED -> R.string.mode_desc_LIMITED
    }

    fun warning(w: ModeWarning): Int = when (w) {
        ModeWarning.NOT_HOME -> R.string.warn_NOT_HOME
        ModeWarning.HIDE_ONLY -> R.string.warn_HIDE_ONLY
        ModeWarning.CALLS_NOT_LIMITED -> R.string.warn_CALLS_NOT_LIMITED
    }

    fun health(i: HealthIssue): Int = when (i) {
        HealthIssue.NOT_DEFAULT_HOME -> R.string.health_NOT_DEFAULT_HOME
        HealthIssue.NO_USAGE_ACCESS -> R.string.health_NO_USAGE_ACCESS
        HealthIssue.NO_OVERLAY -> R.string.health_NO_OVERLAY
        HealthIssue.NO_NOTIFICATIONS -> R.string.health_NO_NOTIFICATIONS
        HealthIssue.NOT_BATTERY_EXEMPT -> R.string.health_NOT_BATTERY_EXEMPT
        HealthIssue.NO_CALL_REDIRECTION -> R.string.health_NO_CALL_REDIRECTION
    }

    /** The same issue as [health], as a few words for the short list (the full line sits behind "details"). */
    fun healthShort(i: HealthIssue): Int = when (i) {
        HealthIssue.NOT_DEFAULT_HOME -> R.string.health_short_NOT_DEFAULT_HOME
        HealthIssue.NO_USAGE_ACCESS -> R.string.health_short_NO_USAGE_ACCESS
        HealthIssue.NO_OVERLAY -> R.string.health_short_NO_OVERLAY
        HealthIssue.NO_NOTIFICATIONS -> R.string.health_short_NO_NOTIFICATIONS
        HealthIssue.NOT_BATTERY_EXEMPT -> R.string.health_short_NOT_BATTERY_EXEMPT
        HealthIssue.NO_CALL_REDIRECTION -> R.string.health_short_NO_CALL_REDIRECTION
    }

    fun impact(i: Impact): Int = when (i) {
        Impact.CRITICAL -> R.string.impact_CRITICAL
        Impact.WEAKER -> R.string.impact_WEAKER
        Impact.INFO -> R.string.impact_INFO
    }

    fun tier(t: Int): Int = when (t) {
        0 -> R.string.tier_0
        1 -> R.string.tier_1
        else -> R.string.tier_2
    }

    fun result(r: NetResult): Int = when (r) {
        NetResult.OK -> R.string.result_OK
        NetResult.OFFLINE -> R.string.result_OFFLINE
        NetResult.START_FAILED -> R.string.result_START_FAILED
        NetResult.UNREACHABLE -> R.string.result_UNREACHABLE
        NetResult.WRONG_PHONE -> R.string.result_WRONG_PHONE
        NetResult.BROKEN -> R.string.result_BROKEN
        NetResult.NOT_PAIRED -> R.string.result_NOT_PAIRED
        NetResult.REJECTED -> R.string.result_REJECTED
        NetResult.KID_ERROR -> R.string.result_KID_ERROR
        NetResult.CONFLICT -> R.string.result_CONFLICT
        NetResult.NOT_FOUND -> R.string.result_NOT_FOUND
        NetResult.NO_CHILD -> R.string.result_NO_CHILD
        NetResult.EXPIRED -> R.string.result_EXPIRED
        NetResult.GONE -> R.string.result_GONE
    }

    fun notice(n: Notice): Int = when (n) {
        Notice.CONFLICT -> R.string.notice_CONFLICT
        Notice.KID_COULD_NOT_SAVE -> R.string.notice_KID_COULD_NOT_SAVE
        Notice.NOT_PAIRED_ANYMORE -> R.string.notice_NOT_PAIRED_ANYMORE
        Notice.REJECTED -> R.string.notice_REJECTED
        Notice.POLICY_RESET -> R.string.notice_POLICY_RESET
        Notice.POLICY_RESET_SET_BY_OTHER -> R.string.notice_POLICY_RESET_SET_BY_OTHER
    }

    fun pairFailure(f: PairFailure): Int = when (f) {
        PairFailure.NO_PARENT_NAME -> R.string.pair_fail_NO_PARENT_NAME
        PairFailure.TEXT_EMPTY -> R.string.pair_fail_TEXT_EMPTY
        PairFailure.NOT_A_PAIRING_TEXT -> R.string.pair_fail_NOT_A_PAIRING_TEXT
        PairFailure.OTHER_VERSION -> R.string.pair_fail_OTHER_VERSION
        PairFailure.INVALID_TEXT -> R.string.pair_fail_INVALID_TEXT
        PairFailure.CODE_REJECTED -> R.string.pair_fail_CODE_REJECTED
        PairFailure.OFFLINE -> R.string.pair_fail_OFFLINE
        PairFailure.START_FAILED -> R.string.result_START_FAILED
        PairFailure.UNREACHABLE -> R.string.pair_fail_UNREACHABLE
        PairFailure.WRONG_PHONE -> R.string.pair_fail_WRONG_PHONE
        PairFailure.BROKEN -> R.string.pair_fail_BROKEN
    }

    fun contactError(r: ContactsEdit.Reason): Int = when (r) {
        ContactsEdit.Reason.NAME_INVALID -> R.string.contacts_err_NAME_INVALID
        ContactsEdit.Reason.NUMBER_INVALID -> R.string.contacts_err_NUMBER_INVALID
        ContactsEdit.Reason.SHORT_NUMBER -> R.string.contacts_err_SHORT_NUMBER
        ContactsEdit.Reason.DUPLICATE -> R.string.contacts_err_DUPLICATE
        ContactsEdit.Reason.TOO_MANY -> R.string.contacts_err_TOO_MANY
    }

    fun pinError(c: PinInput.Check): Int? = when (c) {
        PinInput.Check.OK -> null
        PinInput.Check.INVALID -> R.string.pin_err_INVALID
        PinInput.Check.MISMATCH -> R.string.pin_err_MISMATCH
    }

    /** "Partial · 3 apps · 2 parents' numbers". */
    @Composable
    fun summary(d: PolicyDraft): String =
        stringResource(R.string.summary_rules, stringResource(mode(d.mode)), d.allowlist.size, d.contacts.size)

    @Composable
    fun time(ts: Long): String =
        if (ts <= 0) stringResource(R.string.time_unknown)
        else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(ts))

    /** A child's name for the screen: never empty (lead fix: default label). */
    @Composable
    fun childName(name: String): String = name.ifBlank { stringResource(R.string.child_default_name) }
}
