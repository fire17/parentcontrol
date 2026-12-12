package com.fire17.parentcontrol.parent.ui2

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fire17.parentcontrol.parent.R
import com.fire17.parentcontrol.parent.logic.Child
import com.fire17.parentcontrol.parent.logic.LaterEdit
import com.fire17.parentcontrol.parent.logic.NetResult
import com.fire17.parentcontrol.parent.logic.ParentController
import com.fire17.parentcontrol.parent.ui.LocalPColors
import com.fire17.parentcontrol.parent.ui.NowBody
import com.fire17.parentcontrol.parent.ui.NowBodyState
import com.fire17.parentcontrol.parent.ui.NowGlyph
import com.fire17.parentcontrol.parent.ui.NowKind
import com.fire17.parentcontrol.parent.ui.nowDesc
import com.fire17.parentcontrol.parent.ui.nowTitle

/*
 * Slice 3 (PARENT-V2-DESIGN §5.1 H6): "just for now" as three tiles, each opening a bottom sheet that holds what the
 * old expanding row held. The sheet's body IS the old row's body ([NowBody], moved out of RightNow), so every choice
 * makes the same `act` / `actLater` as before, behind Home's actor (the app lock). The sheet closes as a choice is sent.
 */

/** An open "just for now" sheet, saveable as "KIND|childId" (+ "|later" = opened on its "start later" form, pictures only). */
internal data class NowSheet(val kind: NowKind, val childId: String, val later: Boolean = false) {
    fun encode(): String = "${kind.name}|$childId" + if (later) "|later" else ""

    companion object {
        fun decode(s: String?): NowSheet? {
            val p = s?.split('|') ?: return null
            val k = NowKind.entries.firstOrNull { it.name == p.getOrNull(0) } ?: return null
            val id = p.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return null
            return NowSheet(k, id, p.getOrNull(2) == "later")
        }
    }
}

/** H6: three tiles, 101 × 84 dp minimum (the height grows with the font), a 40 dp disc with the glyph, a two-line label. */
@Composable
internal fun NowTiles(enabled: Boolean, onOpen: (NowKind) -> Unit) {
    val pc = LocalPColors.current
    // The three tiles are one height: the tallest (a label that wraps to two lines) sets it for all.
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (k in NowKind.entries) {
            Column(
                Modifier.weight(1f).fillMaxHeight().heightIn(min = 84.dp).clip(TileShape).background(pc.surface).border(1.dp, pc.hairline, TileShape)
                    .clickable(enabled = enabled, role = Role.Button) { onOpen(k) }.padding(horizontal = 6.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(pc.surfaceAlt), contentAlignment = Alignment.Center) { NowGlyph(k, pc.ink) }
                Text(stringResource(if (k == NowKind.OPEN) R.string.v2_now_open_short else nowTitle(k)), style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center, maxLines = 2)
            }
        }
    }
}

/**
 * The open sheet, over the whole shell. [run] = Home's actor with the setup card's G4 tick (a confirmed act).
 * Back: from "start later" to the choices first, then it closes the sheet.
 */
@Composable
internal fun NowSheetHost(controller: ParentController, sheet: NowSheet?, child: Child?, busy: Boolean,
                          run: (Child) -> ((suspend () -> NetResult) -> Unit), onClose: () -> Unit) {
    // The last sheet stays drawn while it slides out.
    var last by remember { mutableStateOf<Pair<NowSheet, Child>?>(null) }
    val open = if (sheet != null && child != null && child.v2.isV2 && child.v2.known != null) sheet to child else null
    if (open != null) last = open
    PSheet(visible = open != null, onDismiss = onClose) {
        val (s, c) = last ?: return@PSheet
        val rules = c.v2.known?.rules ?: return@PSheet
        val pc = LocalPColors.current
        // One state per opening: a fresh sheet starts on its choices, an empty search and no app picked.
        val st = remember(s) { NowBodyState(if (s.later) LaterEdit.begin(s.kind.later, rules, controller.now()) else null) }
        if (open != null && s.kind == NowKind.OPEN) LaunchedEffect(s) { if (st.apps == null) st.loadApps(controller, c.id) }
        if (open != null && st.later != null) BackHandler { st.later = null }
        Text(stringResource(nowTitle(s.kind)), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
        Text(stringResource(nowDesc(s.kind)), style = MaterialTheme.typography.bodyMedium, color = pc.inkMuted)
        NowBody(controller, c, rules, s.kind, busy, run(c), st, Modifier.fillMaxWidth().padding(top = 4.dp), onSent = onClose)
    }
}
