package com.kastaem.stock.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import com.kastaem.stock.data.BackBody
import com.kastaem.stock.data.Issue
import com.kastaem.stock.data.IssueLine
import com.kastaem.stock.data.IssueSummary
import com.kastaem.stock.data.IssueTo
import com.kastaem.stock.data.NewIssue
import com.kastaem.stock.data.QtyItem
import com.kastaem.stock.data.ShopApi
import com.kastaem.stock.data.ShopRepo
import com.kastaem.stock.data.say
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Who stock goes to: one of the departments, one of the staff, or a name typed in */
data class Taker(val kind: String, val id: String?, val name: String)

/**
 * Issuing stock (backend `issues.rs`): scan what's going out of this store, say who takes
 * it, send. For products that keep batches the server takes the batch that expires first.
 * Tapping an earlier issue opens it: what wasn't used is brought back into the store it
 * left (into its batches), up to what's still out.
 */
@HiltViewModel
class IssueViewModel @Inject constructor(private val api: ShopApi, val shop: ShopRepo, private val fb: Feedback) : ViewModel() {
    private val _to = MutableStateFlow<IssueTo?>(null)
    val to = _to.asStateFlow()
    private val _recent = MutableStateFlow<List<IssueSummary>?>(null)
    val recent = _recent.asStateFlow()
    private val _taker = MutableStateFlow<Taker?>(null)
    val taker = _taker.asStateFlow()
    private val _lines = MutableStateFlow<List<Line>>(emptyList())
    val lines = _lines.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _done = MutableStateFlow<String?>(null)
    val done = _done.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    var note: String = ""

    /** An earlier issue, open to bring back what wasn't used */
    private val _viewing = MutableStateFlow<Issue?>(null)
    val viewing = _viewing.asStateFlow()
    /** What's coming back, per product */
    private val _back = MutableStateFlow<Map<String, Double>>(emptyMap())
    val backing = _back.asStateFlow()

    fun open(id: String) = viewModelScope.launch {
        _error.value = null; _done.value = null; _back.value = emptyMap()
        runCatching { api.issue(id) }.onSuccess { _viewing.value = it }.onFailure { _error.value = it.say() }
    }

    fun close(): Boolean {
        if (_viewing.value == null) return false
        _viewing.value = null; _back.value = emptyMap(); _error.value = null
        load()
        return true
    }

    fun setBack(productId: String, quantity: Double) {
        _back.value = (_back.value + (productId to quantity)).filterValues { it > 0 }
    }

    /** A scan while an issue is open: one more of it back (up to what's still out) */
    fun backCode(c: String) = viewModelScope.launch {
        val i = _viewing.value ?: return@launch
        runCatching { api.find(c) }.onSuccess { p ->
            val l = i.lines.firstOrNull { it.productId == p.id }
            if (l == null) { _error.value = "${p.name} wasn't on IS-${i.number}"; fb.bad(); return@onSuccess }
            val now = (_back.value[l.productId] ?: 0.0) + (p.scan?.quantity ?: 1.0)
            if (now > l.out + 1e-9) { _error.value = "Only ${amount(l.out, l.unit)} of ${l.name} is still out"; fb.bad(); return@onSuccess }
            setBack(l.productId, now); _error.value = null; fb.ok()
        }.onFailure { _error.value = it.say(); fb.bad() }
    }

    fun bringBack() = viewModelScope.launch {
        val i = _viewing.value ?: return@launch
        val items = _back.value.map { (id, q) -> QtyItem(id, q) }
        if (items.isEmpty()) { _error.value = "Say how much came back"; return@launch }
        _busy.value = true
        runCatching { api.bringBack(i.id, BackBody(items, "Brought back on Kastaem Stock")) }
            .onSuccess { r ->
                _done.value = "Back into ${r.branchName}: ${items.size} product${if (items.size == 1) "" else "s"}, worth ${kes(items.sumOf { q -> q.quantity * (r.lines.firstOrNull { it.productId == q.productId }?.unitCost ?: 0.0) })}."
                _viewing.value = r; _back.value = emptyMap(); _error.value = null; fb.ok()
            }
            .onFailure { _error.value = it.say(); fb.bad() }
        _busy.value = false
    }

    fun load() = viewModelScope.launch {
        runCatching { api.issueTo() }.onSuccess { _to.value = it }.onFailure { _error.value = it.say() }
        runCatching { api.issues(shop.branch.value?.id, 20).issues }.onSuccess { _recent.value = it }.onFailure { _recent.value = emptyList() }
    }

    fun pick(t: Taker?) { _taker.value = t }

    fun code(c: String) = viewModelScope.launch {
        runCatching { api.find(c) }.onSuccess { p ->
            if (!p.trackStock) { _error.value = "${p.name} isn't counted in stock"; fb.bad(); return@onSuccess }
            val q = p.scan?.quantity ?: 1.0
            val i = _lines.value.indexOfFirst { it.productId == p.id }
            _lines.value = if (i >= 0) _lines.value.mapIndexed { j, l -> if (j == i) l.copy(quantity = l.quantity + q) else l }
            else _lines.value + Line(p.id, p.name, p.unit, p.fractional, q, p.costPrice, p.heldAt(shop.branch.value?.id))
            _error.value = null; _done.value = null
            fb.ok()
        }.onFailure { _error.value = it.say(); fb.bad() }
    }

    fun set(productId: String, quantity: Double) {
        _lines.value = _lines.value.map { if (it.productId == productId) it.copy(quantity = quantity) else it }.filter { it.quantity > 0 }
    }

    fun send() = viewModelScope.launch {
        val from = shop.branch.value ?: return@launch
        val t = _taker.value?.takeIf { it.kind != "name" || it.name.isNotBlank() } ?: run { _error.value = "Say who it's going to"; return@launch }
        _busy.value = true
        runCatching {
            api.newIssue(
                NewIssue(
                    branchId = from.id,
                    departmentId = t.id.takeIf { t.kind == "department" },
                    staffId = t.id.takeIf { t.kind == "staff" },
                    receivedBy = t.name.trim().takeIf { t.kind == "name" },
                    note = note.ifBlank { null },
                    items = _lines.value.map { QtyItem(it.productId, it.quantity) },
                )
            )
        }.onSuccess { i ->
            _done.value = "IS-${i.number}: ${i.items} product${if (i.items == 1) "" else "s"} to ${i.departmentName ?: i.receivedBy}, worth ${kes(i.valueKes)}."
            _lines.value = emptyList(); note = ""
            load(); fb.ok()
        }.onFailure { _error.value = it.say(); fb.bad() }
        _busy.value = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IssueScreen(onBack: () -> Unit, vm: IssueViewModel = hiltViewModel()) {
    val to by vm.to.collectAsState()
    val recent by vm.recent.collectAsState()
    val taker by vm.taker.collectAsState()
    val lines by vm.lines.collectAsState()
    val error by vm.error.collectAsState()
    val done by vm.done.collectAsState()
    val busy by vm.busy.collectAsState()
    val branch by vm.shop.branch.collectAsState()
    val viewing by vm.viewing.collectAsState()
    val backing by vm.backing.collectAsState()
    var editing by remember { mutableStateOf<Line?>(null) }
    var backLine by remember { mutableStateOf<IssueLine?>(null) }
    LaunchedEffect(Unit) { vm.load() }
    val leave = { if (!vm.close()) onBack() }
    BackHandler(onBack = leave)
    Scaffold(topBar = { Bar(viewing?.let { "IS-${it.number}" } ?: "Issue stock", viewing?.let { it.departmentName ?: it.receivedBy } ?: branch?.name, leave) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize(), verticalArrangement = Gap) {
            error?.let { Banner(it, Bad) }
            done?.let { Banner(it, Ok) }
            val v = viewing
            if (v != null) {
                IssueView(v, backing, busy, onScan = vm::backCode, onLine = { backLine = it }, onBringBack = vm::bringBack, modifier = Modifier.weight(1f))
                return@Column
            }
            var open by remember { mutableStateOf(false) }
            ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
                OutlinedTextField(
                    value = when (taker?.kind) { null -> "Choose…"; "name" -> "Someone else"; else -> taker!!.name },
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Going to") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
                    modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                )
                ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    to?.departments?.forEach { d -> DropdownMenuItem(text = { Text(d.name) }, onClick = { vm.pick(Taker("department", d.id, d.name)); open = false }) }
                    to?.staff?.forEach { p -> DropdownMenuItem(text = { Text(p.name, color = MaterialTheme.colorScheme.onSurfaceVariant) }, onClick = { vm.pick(Taker("staff", p.id, p.name)); open = false }) }
                    DropdownMenuItem(text = { Text("Someone else (type their name)") }, onClick = { vm.pick(Taker("name", null, "")); open = false })
                }
            }
            if (taker?.kind == "name") {
                var n by remember { mutableStateOf("") }
                OutlinedTextField(n, { n = it.take(120); vm.pick(Taker("name", null, n)) }, label = { Text("Their name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            ScanInput(vm::code)
            LazyColumn(Modifier.weight(1f), verticalArrangement = Gap) {
                items(lines.size) { i ->
                    val l = lines[i]
                    val held = l.outstanding ?: 0.0
                    Card(onClick = { editing = l }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) { Text(l.name); Note("${branch?.name} holds ${amount(held, l.unit)}", if (held < l.quantity) Bad else MaterialTheme.colorScheme.onSurfaceVariant) }
                            Text(qty(l.quantity), style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
                if (lines.isEmpty() && !recent.isNullOrEmpty()) {
                    item { Section("Issued from ${branch?.name ?: "here"} lately") }
                    items(recent!!.size) { i ->
                        val r = recent!![i]
                        Card(onClick = { vm.open(r.id) }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(12.dp)) {
                                Text("IS-${r.number} · ${r.departmentName ?: r.receivedBy}", fontWeight = FontWeight.SemiBold)
                                Note("${r.items} product${if (r.items == 1) "" else "s"} · ${kes(r.valueKes)} · ${r.createdAt.take(10)} · tap to bring back")
                            }
                        }
                    }
                }
            }
            if (lines.isNotEmpty()) {
                var n by remember { mutableStateOf("") }
                OutlinedTextField(n, { n = it.take(300); vm.note = n }, label = { Text("What it's for (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            val ready = taker != null && (taker!!.kind != "name" || taker!!.name.isNotBlank())
            Button(enabled = !busy && lines.isNotEmpty() && ready, onClick = vm::send, modifier = Modifier.fillMaxWidth()) {
                Text(if (busy) "Issuing…" else if (!ready) "Choose who it's going to" else "Issue ${lines.size} product${if (lines.size == 1) "" else "s"}")
            }
        }
    }
    editing?.let { l ->
        var q by remember(l) { mutableStateOf(qty(l.quantity).replace(",", "")) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(l.name) },
            text = { OutlinedTextField(q, { q = it.filter { ch -> ch.isDigit() || (l.fractional && ch == '.') } }, label = { Text("How many to issue (0 takes it off)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) },
            confirmButton = { TextButton(onClick = { vm.set(l.productId, q.toDoubleOrNull() ?: 0.0); editing = null }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
    backLine?.let { l ->
        var q by remember(l) { mutableStateOf(backing[l.productId]?.let { qty(it).replace(",", "") } ?: "") }
        val n = q.toDoubleOrNull() ?: 0.0
        val tooMany = n > l.out + 1e-9
        AlertDialog(
            onDismissRequest = { backLine = null },
            title = { Text(l.name) },
            text = {
                OutlinedTextField(q, { q = it.filter { ch -> ch.isDigit() || (l.fractional && ch == '.') } }, label = { Text("How many came back") }, isError = tooMany,
                    supportingText = { Text(if (tooMany) "Only ${amount(l.out, l.unit)} is still out" else "Up to ${amount(l.out, l.unit)}") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            },
            confirmButton = { TextButton(enabled = !tooMany, onClick = { vm.setBack(l.productId, n); backLine = null }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { backLine = null }) { Text("Cancel") } },
        )
    }
}

/** An earlier issue: what went, what's back, and what's coming back now */
@Composable
private fun IssueView(
    i: Issue,
    backing: Map<String, Double>,
    busy: Boolean,
    onScan: (String) -> Unit,
    onLine: (IssueLine) -> Unit,
    onBringBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val open = i.lines.any { it.out > 0 }
    Note("From ${i.branchName} · ${i.createdAt.take(10)} · by ${i.byName}${i.note?.let { " · $it" } ?: ""}")
    if (open) {
        Note("Scan what came back, or tap a product to type how many.")
        ScanInput(onScan)
    } else {
        Note("Everything on this issue has been used or brought back.")
    }
    LazyColumn(modifier, verticalArrangement = Gap) {
        items(i.lines.size) { k ->
            val l = i.lines[k]
            val coming = backing[l.productId] ?: 0.0
            Card(onClick = { if (l.out > 0) onLine(l) }, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(l.name)
                        Note(buildString {
                            append("Issued ${amount(l.quantity, l.unit)}")
                            if (l.returned > 0) append(" · ${qty(l.returned)} back")
                            if (l.out > 0) append(" · ${qty(l.out)} still out")
                        })
                        l.batches?.takeIf { it.isNotEmpty() }?.let { b ->
                            Note(b.joinToString(" · ") { "${qty(it.quantity)} from ${it.lot ?: "no number"}${it.expiresOn?.let { d -> " (exp. $d)" } ?: ""}" })
                        }
                    }
                    if (coming > 0) Text("+${qty(coming)}", style = MaterialTheme.typography.titleLarge, color = Ok)
                }
            }
        }
    }
    Note("Used: ${kes(i.valueKes - i.returnedKes)}${if (i.returnedKes > 0) " (${kes(i.returnedKes)} back)" else ""}")
    if (open) {
        Button(enabled = !busy && backing.isNotEmpty(), onClick = onBringBack, modifier = Modifier.fillMaxWidth()) {
            Text(if (busy) "Saving…" else if (backing.isEmpty()) "Scan or tap what came back" else "Bring ${backing.size} product${if (backing.size == 1) "" else "s"} back into ${i.branchName}")
        }
    }
}
