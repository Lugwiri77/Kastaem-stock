package com.kastaem.stock.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kastaem.stock.data.CatalogCache
import com.kastaem.stock.data.Count
import com.kastaem.stock.data.CountQueue
import com.kastaem.stock.data.CountSummary
import com.kastaem.stock.data.NewCount
import com.kastaem.stock.data.QueuedScan
import com.kastaem.stock.data.ShopApi
import com.kastaem.stock.data.ShopRepo
import com.kastaem.stock.data.isOffline
import com.kastaem.stock.data.say
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The count this device was on, so it can carry on with no signal (even after a restart) */
data class OpenCount(val id: String, val number: Long, val branchId: String)

@HiltViewModel
class CountViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val api: ShopApi,
    val shop: ShopRepo,
    val queue: CountQueue,
    private val catalog: CatalogCache,
    private val fb: Feedback,
) : ViewModel() {
    private val prefs = context.getSharedPreferences("stock_count", Context.MODE_PRIVATE)
    private val _list = MutableStateFlow<List<CountSummary>?>(null)
    val list = _list.asStateFlow()
    private val _open = MutableStateFlow<OpenCount?>(null)
    val open = _open.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _offline = MutableStateFlow(false)
    val offline = _offline.asStateFlow()
    private val _finished = MutableStateFlow<Count?>(null)
    val finished = _finished.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    private fun saved(): OpenCount? {
        val id = prefs.getString("id", null) ?: return null
        return OpenCount(id, prefs.getLong("number", 0), prefs.getString("branch", "") ?: "")
    }

    private fun remember(c: OpenCount?) {
        prefs.edit().apply { if (c == null) clear() else putString("id", c.id).putLong("number", c.number).putString("branch", c.branchId) }.apply()
        _open.value = c
    }

    fun load() = viewModelScope.launch {
        val here = shop.branch.value?.id
        runCatching { api.counts().counts }
            .onSuccess { all ->
                _offline.value = false
                _list.value = all.filter { it.branchId == here }
                // The count this device was on was finished elsewhere: let it go
                saved()?.let { s -> if (all.none { it.id == s.id && it.status == "open" }) remember(null) }
            }
            .onFailure {
                _offline.value = it.isOffline()
                _list.value = emptyList()
                if (!it.isOffline()) _error.value = it.say()
            }
        val s = saved()
        if (s != null && s.branchId == here) _open.value = s
    }

    fun start() = viewModelScope.launch {
        val b = shop.branch.value ?: return@launch
        _busy.value = true
        runCatching { api.newCount(NewCount(b.id, "Scanned on Kastaem Stock")) }
            .onSuccess { c -> queue.noteCount(c); remember(OpenCount(c.id, c.number, b.id)); _error.value = null }
            .onFailure { _error.value = it.say() }
        _busy.value = false
    }

    fun resume(c: CountSummary) {
        remember(OpenCount(c.id, c.number, c.branchId ?: shop.branch.value?.id.orEmpty()))
        viewModelScope.launch { runCatching { api.count(c.id) }.onSuccess(queue::noteCount) }
    }

    fun leave() { _open.value = null; _finished.value = null; load() }

    /** A scan: saved on the device at once, sent when it can be */
    fun code(code: String) {
        val c = _open.value ?: return
        val known = catalog.lookup(code)
        queue.add(c.id, code, null, 1.0, known?.first?.name, known?.first?.unit, known?.second ?: 1.0)
        if (known != null) fb.ok() else fb.bad()
    }

    /** Typed: so many of a product (a whole shelf at once), or below 0 to take some off */
    fun add(productId: String, name: String, unit: String, quantity: Double) {
        val c = _open.value ?: return
        if (quantity == 0.0) return
        queue.add(c.id, null, productId, quantity, name, unit, 1.0)
        fb.ok()
    }

    /** Takes the last scan back off (a scan sent with the opposite quantity) */
    fun undo(s: QueuedScan) {
        val c = _open.value ?: return
        queue.add(c.id, s.code, s.productId, -s.quantity, s.name, s.unit, s.units)
    }

    fun finish() = viewModelScope.launch {
        val c = _open.value ?: return@launch
        if (queue.waiting(c.id) > 0) { _error.value = "Some scans haven't reached Kastaem yet. Finish once they're sent."; queue.sendNow(); return@launch }
        _busy.value = true
        runCatching { api.finishCount(c.id) }
            .onSuccess { done -> _finished.value = done; queue.forget(c.id); remember(null); _error.value = null; fb.ok() }
            .onFailure { _error.value = it.say() }
        _busy.value = false
    }
}

/** What's counted of a product so far: from Kastaem, plus scans still on the device */
private data class Tally(val productId: String?, val name: String, val unit: String, val counted: Double, val waiting: Double)

@Composable
fun CountScreen(onBack: () -> Unit, vm: CountViewModel = hiltViewModel()) {
    val list by vm.list.collectAsState()
    val open by vm.open.collectAsState()
    val error by vm.error.collectAsState()
    val offline by vm.offline.collectAsState()
    val finished by vm.finished.collectAsState()
    val busy by vm.busy.collectAsState()
    val branch by vm.shop.branch.collectAsState()
    val scans by vm.queue.scans.collectAsState()
    val counts by vm.queue.counts.collectAsState()
    val queueOffline by vm.queue.offline.collectAsState()
    var adding by remember { mutableStateOf<Tally?>(null) }
    var tab by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { vm.load() }
    BackHandler { if (open != null || finished != null) vm.leave() else onBack() }

    val c = open
    Scaffold(topBar = { Bar(c?.let { "Count C-${it.number}" } ?: "Count", branch?.name, { if (open != null || finished != null) vm.leave() else onBack() }) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize(), verticalArrangement = Gap) {
            error?.let { Banner(it, Bad) }
            finished?.let { f ->
                Banner("Count C-${f.number} finished: each product counted is now what was counted.", Ok)
                val off = f.items.orEmpty().filter { it.difference != 0.0 }
                Note(if (off.isEmpty()) "Everything matched." else "${off.size} product${if (off.size == 1) "" else "s"} differed" + (f.differenceValueKes?.let { ", worth ${kes(it)} at cost" } ?: "") + ".")
                LazyColumn(verticalArrangement = Gap) {
                    items(off.size) { i ->
                        val it = off[i]
                        Row(Modifier.fillMaxWidth()) {
                            Text(it.name, Modifier.weight(1f))
                            Text((if (it.difference > 0) "+" else "") + qty(it.difference), color = if (it.difference < 0) Bad else Ok)
                        }
                    }
                }
                return@Column
            }
            if (c == null) {
                if (offline) Banner("No signal. A count already started on this device carries on offline; a new one needs a signal.", Bad)
                val openOne = list.orEmpty().firstOrNull { it.status == "open" }
                if (openOne != null) {
                    Button(onClick = { vm.resume(openOne) }, modifier = Modifier.fillMaxWidth()) { Text("Carry on with count C-${openOne.number} (${openOne.items} products so far)") }
                } else {
                    Button(enabled = !busy && list != null && !offline, onClick = vm::start, modifier = Modifier.fillMaxWidth()) { Text("Start a count of ${branch?.name ?: "this branch"}") }
                }
                Note("Scan each item as you count it: every scan is one more on the shelf (a carton's barcode, its units). Several people can count the same count on their own devices. Finishing sets each counted product's stock to what was counted.")
                Section("Earlier counts")
                LazyColumn(verticalArrangement = Gap) {
                    items(list.orEmpty().filter { it.status != "open" }.size) { i ->
                        val x = list!!.filter { it.status != "open" }[i]
                        Note("C-${x.number} · ${x.status} · ${x.items} products · ${x.createdAt.take(10)}")
                    }
                }
                return@Column
            }
            val mine = scans.filter { it.countId == c.id }
            val waiting = mine.count { it.status == QueuedScan.WAITING }
            when {
                waiting > 0 && queueOffline -> Banner("No signal: $waiting scan${if (waiting == 1) "" else "s"} saved on this device. They'll send by themselves.", MaterialTheme.colorScheme.tertiary)
                waiting > 0 -> Note("Sending $waiting…")
            }
            ScanInput(vm::code)
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Scans") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Counted") })
            }
            if (tab == 0) {
                LazyColumn(Modifier.weight(1f), verticalArrangement = Gap) {
                    items(mine.size.coerceAtMost(200)) { i ->
                        val s = mine[i]
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(s.name ?: s.code ?: "?", fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal)
                                Note(
                                    when (s.status) {
                                        QueuedScan.COUNTED -> "Counted" + (s.counted?.let { " · ${qty(it)} so far" } ?: "")
                                        QueuedScan.REFUSED -> s.error ?: "Not counted"
                                        else -> if (s.name == null) "Saved: Kastaem will check this code" else "Saved on this device"
                                    },
                                    color = if (s.status == QueuedScan.REFUSED) Bad else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            val added = s.quantity * s.units
                            Text((if (added > 0) "+" else "") + qty(added), color = if (added < 0) Bad else MaterialTheme.colorScheme.onSurface)
                            if (i == 0 && s.status != QueuedScan.REFUSED && s.quantity > 0) {
                                Spacer(Modifier.width(8.dp))
                                TextButton(onClick = { vm.undo(s) }) { Text("Undo") }
                            }
                        }
                    }
                }
            } else {
                val server = counts[c.id]?.items.orEmpty()
                val wait = mine.filter { it.status == QueuedScan.WAITING }
                val tallies = (server.map { Tally(it.productId, it.name, it.unit, it.counted, 0.0) } +
                    wait.groupBy { it.productId ?: it.name ?: it.code }.map { (_, g) -> Tally(g[0].productId, g[0].name ?: g[0].code ?: "?", g[0].unit ?: "", 0.0, g.sumOf { it.quantity * it.units }) })
                    // By name: a code scanned offline isn't tied to its product until Kastaem says
                    .groupBy { it.name }
                    .map { (_, g) -> g.reduce { a, b -> a.copy(counted = a.counted + b.counted, waiting = a.waiting + b.waiting, productId = a.productId ?: b.productId) } }
                    .sortedBy { it.name.lowercase() }
                Note("${tallies.size} products. Tap one to add a number counted by hand.")
                LazyColumn(Modifier.weight(1f), verticalArrangement = Gap) {
                    items(tallies.size) { i ->
                        val t = tallies[i]
                        Card(onClick = { if (t.productId != null) adding = t }, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(12.dp)) {
                                Text(t.name, Modifier.weight(1f))
                                Text(amount(t.counted + t.waiting, t.unit) + if (t.waiting != 0.0) " *" else "", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                if (wait.isNotEmpty()) Note("* includes scans still on this device")
            }
            Row(horizontalArrangement = Gap) {
                OutlinedButton(onClick = vm::leave) { Text("Pause") }
                Button(enabled = !busy && waiting == 0, onClick = vm::finish, modifier = Modifier.weight(1f)) { Text(if (busy) "Finishing…" else "Finish the count") }
            }
        }
    }
    adding?.let { t ->
        var n by remember(t) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = null },
            title = { Text(t.name) },
            text = {
                Column(verticalArrangement = Gap) {
                    Note("Counted so far: ${amount(t.counted + t.waiting, t.unit)}. Add how many more (below 0 takes off)?")
                    OutlinedTextField(n, { n = it.filter { ch -> ch.isDigit() || ch == '.' || ch == '-' } }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
            },
            confirmButton = { TextButton(onClick = { n.toDoubleOrNull()?.let { vm.add(t.productId!!, t.name, t.unit, it) }; adding = null }) { Text("Add") } },
            dismissButton = { TextButton(onClick = { adding = null }) { Text("Cancel") } },
        )
    }
}
