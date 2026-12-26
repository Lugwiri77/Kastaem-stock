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
import androidx.compose.material3.CardDefaults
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
import com.kastaem.stock.data.Order
import com.kastaem.stock.data.Product
import com.kastaem.stock.data.ReceiveBody
import com.kastaem.stock.data.ReceiveItem
import com.kastaem.stock.data.ReceiveOrderBody
import com.kastaem.stock.data.ShopApi
import com.kastaem.stock.data.ShopRepo
import com.kastaem.stock.data.Supplier
import com.kastaem.stock.data.say
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** A line being received: what came, at what cost each (and what the order expected) */
data class Line(
    val productId: String,
    val name: String,
    val unit: String,
    val fractional: Boolean,
    val quantity: Double,
    val cost: Double?,
    val outstanding: Double? = null,
    /** A product that keeps batches: the delivery's batch number and expiry date (YYYY-MM-DD) */
    val tracksExpiry: Boolean = false,
    val lot: String? = null,
    val expires: String? = null,
) {
    val needsDate: Boolean get() = tracksExpiry && quantity > 0 && expires == null
}

/** A date typed as YYYY-MM-DD, or null */
fun isoDate(s: String): String? = s.trim().takeIf { Regex("""\d{4}-\d{2}-\d{2}""").matches(it) }
    ?.takeIf { runCatching { java.time.LocalDate.parse(it) }.isSuccess }

@HiltViewModel
class ReceiveViewModel @Inject constructor(private val api: ShopApi, val shop: ShopRepo, private val fb: Feedback) : ViewModel() {
    private val _orders = MutableStateFlow<List<Order>?>(null)
    val orders = _orders.asStateFlow()
    private val _suppliers = MutableStateFlow<List<Supplier>>(emptyList())
    val suppliers = _suppliers.asStateFlow()
    /** null: choosing; an order; or without one ("free") */
    private val _order = MutableStateFlow<Order?>(null)
    val order = _order.asStateFlow()
    private val _free = MutableStateFlow(false)
    val free = _free.asStateFlow()
    private val _lines = MutableStateFlow<List<Line>>(emptyList())
    val lines = _lines.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _last = MutableStateFlow<String?>(null)
    val last = _last.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _done = MutableStateFlow<String?>(null)
    val done = _done.asStateFlow()
    var supplierId: String? = null
    var supplierRef: String = ""

    fun load() = viewModelScope.launch {
        val here = shop.branch.value?.id
        runCatching { api.orders(null).orders }
            .onSuccess { o -> _orders.value = o.filter { it.branchId == here && it.status in setOf("ordered", "partly_received") } }
            .onFailure { _error.value = it.say(); _orders.value = emptyList() }
        runCatching { api.suppliers().suppliers }.onSuccess { s -> _suppliers.value = s.filter { it.active != false } }
    }

    fun openOrder(o: Order) = viewModelScope.launch {
        runCatching { api.order(o.id) }.onSuccess { full ->
            _order.value = full
            // What's still to come, at 0 until scanned
            _lines.value = full.lines.orEmpty().filter { it.outstanding > 0 }.map { Line(it.productId, it.name, it.unit, it.fractional, 0.0, it.unitCost, it.outstanding, it.tracksExpiry) }
            _error.value = null
        }.onFailure { _error.value = it.say() }
    }

    fun startFree() { _free.value = true; _lines.value = emptyList() }

    fun back(): Boolean {
        if (_order.value == null && !_free.value) return false
        _order.value = null; _free.value = false; _lines.value = emptyList(); _done.value = null; _error.value = null
        load()
        return true
    }

    fun code(c: String) = viewModelScope.launch {
        runCatching { api.find(c) }
            .onSuccess { add(it, it.scan?.quantity ?: 1.0); fb.ok() }
            .onFailure { _error.value = it.say(); fb.bad() }
    }

    private fun add(p: Product, q: Double) {
        _error.value = null
        if (!p.trackStock) { _error.value = "${p.name} isn't counted in stock"; return }
        val i = _lines.value.indexOfFirst { it.productId == p.id }
        _lines.value = if (i >= 0) {
            _lines.value.mapIndexed { j, l -> if (j == i) l.copy(quantity = l.quantity + q) else l }
        } else {
            if (_order.value != null) _last.value = "${p.name} isn't on this order: it'll be added to it."
            _lines.value + Line(p.id, p.name, p.unit, p.fractional, q, p.costPrice, tracksExpiry = p.tracksExpiry)
        }
        val l = _lines.value.first { it.productId == p.id }
        _last.value = "${l.name}: ${amount(l.quantity, l.unit)}" + (l.outstanding?.let { " of ${qty(it)} expected" } ?: "") +
            (if (l.needsDate) ". Tap it to enter its expiry date." else "")
        // A product with batches is asked for its date straight away
        if (l.needsDate) _ask.value = l
    }

    /** The line whose expiry date is needed now */
    private val _ask = MutableStateFlow<Line?>(null)
    val ask = _ask.asStateFlow()
    fun asked() { _ask.value = null }

    fun set(productId: String, quantity: Double, cost: Double?, lot: String? = null, expires: String? = null) {
        _lines.value = _lines.value.map { if (it.productId == productId) it.copy(quantity = quantity, cost = cost, lot = lot ?: it.lot, expires = expires ?: it.expires) else it }
    }

    fun save() = viewModelScope.launch {
        val branch = shop.branch.value ?: return@launch
        _lines.value.firstOrNull { it.needsDate }?.let { _error.value = "${it.name} keeps expiry dates: tap it and enter when this delivery expires."; return@launch }
        val items = _lines.value.filter { it.quantity > 0 }.map {
            ReceiveItem(it.productId, it.quantity, it.cost, it.lot?.ifBlank { null }.takeIf { _ -> it.tracksExpiry }, it.expires.takeIf { _ -> it.tracksExpiry })
        }
        if (items.isEmpty()) { _error.value = "Scan what came first"; return@launch }
        _busy.value = true
        val o = _order.value
        runCatching {
            if (o != null) api.receiveOrder(o.id, ReceiveOrderBody(supplierRef.ifBlank { null }, items))
            else api.receive(ReceiveBody(branch.id, supplierId, supplierRef.ifBlank { null }, null, items))
        }.onSuccess {
            _done.value = "Received ${items.size} product${if (items.size == 1) "" else "s"} into ${branch.name}" + (o?.let { " on PO-${it.number}" } ?: "") + "."
            _lines.value = emptyList()
            fb.ok()
        }.onFailure { _error.value = it.say(); fb.bad() }
        _busy.value = false
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReceiveScreen(onBack: () -> Unit, vm: ReceiveViewModel = hiltViewModel()) {
    val orders by vm.orders.collectAsState()
    val order by vm.order.collectAsState()
    val free by vm.free.collectAsState()
    val lines by vm.lines.collectAsState()
    val error by vm.error.collectAsState()
    val last by vm.last.collectAsState()
    val busy by vm.busy.collectAsState()
    val done by vm.done.collectAsState()
    val suppliers by vm.suppliers.collectAsState()
    val branch by vm.shop.branch.collectAsState()
    var editing by remember { mutableStateOf<Line?>(null) }
    val ask by vm.ask.collectAsState()
    LaunchedEffect(ask) { ask?.let { editing = it; vm.asked() } }
    LaunchedEffect(Unit) { vm.load() }
    BackHandler { if (!vm.back()) onBack() }
    val title = order?.let { "PO-${it.number} · ${it.supplierName}" } ?: if (free) "Receive without an order" else "Receive"
    Scaffold(topBar = { Bar(title, branch?.name, { if (!vm.back()) onBack() }) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize(), verticalArrangement = Gap) {
            error?.let { Banner(it, Bad) }
            done?.let { Banner(it, Ok) }
            if (order == null && !free) {
                Button(onClick = vm::startFree, modifier = Modifier.fillMaxWidth()) { Text("Receive without an order") }
                Section("Orders waiting for ${branch?.name ?: "this branch"}")
                when {
                    orders == null -> Note("Loading…")
                    orders!!.isEmpty() -> Note("None. Orders are made on the desktop (Buying).")
                }
                LazyColumn(verticalArrangement = Gap) {
                    items(orders.orEmpty().size) { i ->
                        val o = orders!![i]
                        Card(onClick = { vm.openOrder(o) }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Text("PO-${o.number} · ${o.supplierName}", fontWeight = FontWeight.SemiBold)
                                Note("${o.items ?: 0} products · ${if (o.status == "partly_received") "part received" else "ordered"}${o.expectedOn?.let { " · expected $it" } ?: ""}")
                            }
                        }
                    }
                }
                return@Column
            }
            ScanInput(vm::code)
            last?.let { Text(it, fontWeight = FontWeight.SemiBold) }
            if (free) {
                var open by remember { mutableStateOf(false) }
                var chosen by remember { mutableStateOf<String?>(null) }
                ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
                    OutlinedTextField(
                        value = suppliers.firstOrNull { it.id == chosen }?.name ?: "No supplier",
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("From") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
                        modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable),
                    )
                    ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        DropdownMenuItem(text = { Text("No supplier") }, onClick = { chosen = null; vm.supplierId = null; open = false })
                        suppliers.forEach { s -> DropdownMenuItem(text = { Text(s.name) }, onClick = { chosen = s.id; vm.supplierId = s.id; open = false }) }
                    }
                }
            }
            var ref by remember { mutableStateOf("") }
            OutlinedTextField(ref, { ref = it; vm.supplierRef = it }, label = { Text("Their invoice or delivery number (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            LazyColumn(Modifier.weight(1f), verticalArrangement = Gap) {
                items(lines.size) { i ->
                    val l = lines[i]
                    val short = l.outstanding != null && l.quantity < l.outstanding
                    Card(
                        onClick = { editing = l },
                        modifier = Modifier.fillMaxWidth(),
                        colors = if (l.quantity == 0.0) CardDefaults.cardColors() else CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(l.name)
                                Note(listOfNotNull(l.outstanding?.let { "Expected ${amount(it, l.unit)}" }, l.cost?.let { "at ${kes(it)}" }).joinToString(" "))
                                if (l.tracksExpiry) {
                                    if (l.needsDate) Note("Needs its expiry date: tap to enter it", Bad)
                                    else l.expires?.let { Note("Expires $it${l.lot?.takeIf { x -> x.isNotBlank() }?.let { n -> " · batch $n" } ?: ""}") }
                                }
                            }
                            Text(qty(l.quantity), style = MaterialTheme.typography.titleLarge, color = if (short && l.quantity > 0) Bad else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
            Button(enabled = !busy && lines.any { it.quantity > 0 } && lines.none { it.needsDate }, onClick = vm::save, modifier = Modifier.fillMaxWidth()) {
                Text(if (busy) "Saving…" else "Receive ${lines.count { it.quantity > 0 }} product${if (lines.count { it.quantity > 0 } == 1) "" else "s"}")
            }
        }
    }
    editing?.let { l ->
        var q by remember(l) { mutableStateOf(qty(l.quantity).replace(",", "")) }
        var c by remember(l) { mutableStateOf(l.cost?.let { qty(it).replace(",", "") } ?: "") }
        var lot by remember(l) { mutableStateOf(l.lot.orEmpty()) }
        var exp by remember(l) { mutableStateOf(l.expires.orEmpty()) }
        val badDate = l.tracksExpiry && exp.isNotBlank() && isoDate(exp) == null
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(l.name) },
            text = {
                Column(verticalArrangement = Gap) {
                    OutlinedTextField(q, { q = it.filter { ch -> ch.isDigit() || (l.fractional && ch == '.') } }, label = { Text("How many came (${l.unit})") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    OutlinedTextField(c, { c = it.filter { ch -> ch.isDigit() || ch == '.' } }, label = { Text("Cost each (KES)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                    if (l.tracksExpiry) {
                        OutlinedTextField(exp, { exp = it.filter { ch -> ch.isDigit() || ch == '-' }.take(10) }, label = { Text("Expires (YYYY-MM-DD)") }, isError = badDate,
                            supportingText = { Text(if (badDate) "Like 2027-06-30" else "As printed on the pack") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                        OutlinedTextField(lot, { lot = it.take(40) }, label = { Text("Batch number (optional)") }, singleLine = true)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !badDate, onClick = { vm.set(l.productId, q.toDoubleOrNull() ?: 0.0, c.toDoubleOrNull(), lot, isoDate(exp)); editing = null }) { Text("Done") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}

