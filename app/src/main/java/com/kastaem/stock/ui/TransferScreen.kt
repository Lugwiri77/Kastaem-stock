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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kastaem.stock.data.NewTransfer
import com.kastaem.stock.data.QtyItem
import com.kastaem.stock.data.ShopApi
import com.kastaem.stock.data.ShopRepo
import com.kastaem.stock.data.Transfer
import com.kastaem.stock.data.say
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class TransferViewModel @Inject constructor(private val api: ShopApi, val shop: ShopRepo, private val fb: Feedback) : ViewModel() {
    private val _list = MutableStateFlow<List<Transfer>?>(null)
    val list = _list.asStateFlow()
    private val _viewing = MutableStateFlow<Transfer?>(null)
    val viewing = _viewing.asStateFlow()
    private val _sending = MutableStateFlow(false)
    val sending = _sending.asStateFlow()
    private val _to = MutableStateFlow<String?>(null)
    val to = _to.asStateFlow()
    private val _lines = MutableStateFlow<List<Line>>(emptyList())
    val lines = _lines.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _done = MutableStateFlow<String?>(null)
    val done = _done.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    fun load() = viewModelScope.launch {
        runCatching { api.transfers().transfers }.onSuccess { _list.value = it }.onFailure { _error.value = it.say(); _list.value = emptyList() }
    }

    fun view(t: Transfer?) { _viewing.value = t; _done.value = null; _error.value = null }
    fun startSending() { _sending.value = true; _lines.value = emptyList(); _done.value = null; _error.value = null }
    fun to(id: String) { _to.value = id }

    fun back(): Boolean {
        if (_viewing.value == null && !_sending.value) return false
        _viewing.value = null; _sending.value = false; _error.value = null
        load()
        return true
    }

    fun code(c: String) = viewModelScope.launch {
        runCatching { api.find(c) }.onSuccess { p ->
            if (!p.trackStock) { _error.value = "${p.name} isn't counted in stock"; fb.bad(); return@onSuccess }
            val q = p.scan?.quantity ?: 1.0
            val i = _lines.value.indexOfFirst { it.productId == p.id }
            _lines.value = if (i >= 0) _lines.value.mapIndexed { j, l -> if (j == i) l.copy(quantity = l.quantity + q) else l }
            else _lines.value + Line(p.id, p.name, p.unit, p.fractional, q, null, p.heldAt(shop.branch.value?.id))
            _error.value = null
            fb.ok()
        }.onFailure { _error.value = it.say(); fb.bad() }
    }

    fun set(productId: String, quantity: Double) {
        _lines.value = _lines.value.map { if (it.productId == productId) it.copy(quantity = quantity) else it }.filter { it.quantity > 0 }
    }

    fun send() = viewModelScope.launch {
        val from = shop.branch.value ?: return@launch
        val to = _to.value ?: run { _error.value = "Choose where it's going"; return@launch }
        _busy.value = true
        runCatching { api.newTransfer(NewTransfer(from.id, to, "Sent from Kastaem Stock", _lines.value.map { QtyItem(it.productId, it.quantity) })) }
            .onSuccess { t -> _done.value = "T-${t.number} sent to ${t.toBranchName}: it leaves ${from.name} now and arrives when they receive it."; _lines.value = emptyList(); _sending.value = false; load(); fb.ok() }
            .onFailure { _error.value = it.say(); fb.bad() }
        _busy.value = false
    }

    fun receive(t: Transfer) = viewModelScope.launch {
        _busy.value = true
        runCatching { api.receiveTransfer(t.id) }
            .onSuccess { r -> _done.value = "T-${r.number} received into ${r.toBranchName}."; _viewing.value = r; load(); fb.ok() }
            .onFailure { _error.value = it.say(); fb.bad() }
        _busy.value = false
    }
}

@Composable
fun TransferScreen(onBack: () -> Unit, vm: TransferViewModel = hiltViewModel()) {
    val list by vm.list.collectAsState()
    val viewing by vm.viewing.collectAsState()
    val sending by vm.sending.collectAsState()
    val to by vm.to.collectAsState()
    val lines by vm.lines.collectAsState()
    val error by vm.error.collectAsState()
    val done by vm.done.collectAsState()
    val busy by vm.busy.collectAsState()
    val branch by vm.shop.branch.collectAsState()
    val setup by vm.shop.setup.collectAsState()
    var editing by remember { mutableStateOf<Line?>(null) }
    LaunchedEffect(Unit) { vm.load() }
    BackHandler { if (!vm.back()) onBack() }
    val here = branch?.id
    Scaffold(topBar = { Bar(viewing?.let { "T-${it.number}" } ?: if (sending) "Send stock" else "Transfers", branch?.name, { if (!vm.back()) onBack() }) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize(), verticalArrangement = Gap) {
            error?.let { Banner(it, Bad) }
            done?.let { Banner(it, Ok) }
            val v = viewing
            when {
                v != null -> {
                    Text("${v.fromBranchName} → ${v.toBranchName}", style = MaterialTheme.typography.titleMedium)
                    Note("${if (v.status == "sent") "On its way" else v.status.replaceFirstChar { it.uppercase() }} · sent ${v.createdAt.take(10)}")
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Gap) {
                        items(v.items.size) { i ->
                            val it = v.items[i]
                            Row(Modifier.fillMaxWidth()) { Text(it.name ?: "?", Modifier.weight(1f)); Text(amount(it.quantity, it.unit ?: ""), fontWeight = FontWeight.SemiBold) }
                        }
                    }
                    if (v.status == "sent" && v.toBranchId == here) {
                        Note("Check that everything listed arrived, then receive it: it goes into ${branch?.name}'s stock.")
                        Button(enabled = !busy, onClick = { vm.receive(v) }, modifier = Modifier.fillMaxWidth()) { Text("It's all here: receive it") }
                    }
                }
                sending -> {
                    Note("Going to")
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Gap) {
                        setup?.branches?.filter { it.active && it.id != here }?.forEach { b ->
                            FilterChip(selected = to == b.id, onClick = { vm.to(b.id) }, label = { Text(b.name) })
                        }
                    }
                    ScanInput(vm::code)
                    LazyColumn(Modifier.weight(1f), verticalArrangement = Gap) {
                        items(lines.size) { i ->
                            val l = lines[i]
                            Card(onClick = { editing = l }, modifier = Modifier.fillMaxWidth()) {
                                Row(Modifier.padding(12.dp)) {
                                    Column(Modifier.weight(1f)) { Text(l.name); l.outstanding?.let { Note("${branch?.name} holds ${amount(it, l.unit)}") } }
                                    Text(qty(l.quantity), style = MaterialTheme.typography.titleLarge, color = if ((l.outstanding ?: 0.0) < l.quantity) Bad else MaterialTheme.colorScheme.onSurface)
                                }
                            }
                        }
                    }
                    Button(enabled = !busy && lines.isNotEmpty() && to != null, onClick = vm::send, modifier = Modifier.fillMaxWidth()) {
                        Text(if (busy) "Sending…" else "Send ${lines.size} product${if (lines.size == 1) "" else "s"}")
                    }
                }
                else -> {
                    Button(onClick = vm::startSending, modifier = Modifier.fillMaxWidth()) { Text("Send stock to another branch") }
                    val incoming = list.orEmpty().filter { it.status == "sent" && it.toBranchId == here }
                    Section("Coming to ${branch?.name ?: "this branch"}")
                    if (list != null && incoming.isEmpty()) Note("Nothing on its way.")
                    LazyColumn(verticalArrangement = Gap) {
                        items(incoming.size) { i -> TransferCard(incoming[i]) { vm.view(incoming[i]) } }
                        val rest = list.orEmpty().filter { it !in incoming && (it.fromBranchId == here || it.toBranchId == here) }.take(30)
                        if (rest.isNotEmpty()) item { Section("Earlier") }
                        items(rest.size) { i -> TransferCard(rest[i]) { vm.view(rest[i]) } }
                    }
                }
            }
        }
    }
    editing?.let { l ->
        var q by remember(l) { mutableStateOf(qty(l.quantity).replace(",", "")) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(l.name) },
            text = { OutlinedTextField(q, { q = it.filter { ch -> ch.isDigit() || (l.fractional && ch == '.') } }, label = { Text("How many to send (0 takes it off)") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)) },
            confirmButton = { TextButton(onClick = { vm.set(l.productId, q.toDoubleOrNull() ?: 0.0); editing = null }) { Text("Done") } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun TransferCard(t: Transfer, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text("T-${t.number} · ${t.fromBranchName} → ${t.toBranchName}", fontWeight = FontWeight.SemiBold)
            Note("${t.items.size} products · ${if (t.status == "sent") "on its way" else t.status} · ${t.createdAt.take(10)}")
        }
    }
}
