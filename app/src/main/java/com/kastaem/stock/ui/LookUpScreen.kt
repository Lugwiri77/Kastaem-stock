package com.kastaem.stock.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kastaem.stock.data.Product
import com.kastaem.stock.data.ShopApi
import com.kastaem.stock.data.ShopRepo
import com.kastaem.stock.data.say
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class LookUpViewModel @Inject constructor(private val api: ShopApi, val shop: ShopRepo, private val fb: Feedback) : ViewModel() {
    private val _found = MutableStateFlow<Product?>(null)
    val found = _found.asStateFlow()
    private val _list = MutableStateFlow<List<Product>>(emptyList())
    val list = _list.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    /** A scanned code; anything typed that isn't a code is searched by name */
    fun code(c: String) = viewModelScope.launch {
        runCatching { api.find(c) }
            .onSuccess { _found.value = it; _list.value = emptyList(); _error.value = null; fb.ok() }
            .onFailure { e ->
                val byName = runCatching { api.products(c, shop.branch.value?.id, 20).products }.getOrDefault(emptyList())
                if (byName.isNotEmpty()) {
                    _list.value = byName; _found.value = null; _error.value = null
                } else {
                    _error.value = e.say(); _found.value = null; fb.bad()
                }
            }
    }

    fun pick(p: Product) { _found.value = p; _list.value = emptyList() }
}

@Composable
fun LookUpScreen(onBack: () -> Unit, vm: LookUpViewModel = hiltViewModel()) {
    val found by vm.found.collectAsState()
    val list by vm.list.collectAsState()
    val error by vm.error.collectAsState()
    val branch by vm.shop.branch.collectAsState()
    val setup by vm.shop.setup.collectAsState()
    Scaffold(topBar = { Bar("Look up", branch?.name, onBack) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize(), verticalArrangement = Gap) {
            ScanInput(vm::code, hint = "Scan, or type a code or name")
            error?.let { Banner(it, Bad) }
            LazyColumn(verticalArrangement = Gap) {
                items(list.size) { i ->
                    val p = list[i]
                    Card(onClick = { vm.pick(p) }, modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp)) {
                            Text(p.name, Modifier.weight(1f))
                            if (p.trackStock) Text(amount(p.heldAt(branch?.id), p.unit), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                found?.let { p ->
                    item {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Gap) {
                                Text(p.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                p.scan?.takeIf { it.kind != "item" }?.let { sc ->
                                    Note(when (sc.kind) {
                                        "pack" -> "This code is ${sc.label ?: "a pack"}: ${amount(sc.quantity, p.unit)}"
                                        else -> "A scale label: ${amount(sc.quantity, p.unit)}${sc.priceKes?.let { " for ${kes(it)}" } ?: ""}"
                                    })
                                }
                                if (setup?.sells != false) Text(if (p.sellPrice > 0) kes(p.sellPrice) else "Priced at the till", style = MaterialTheme.typography.headlineSmall)
                                p.costPrice?.let { Note("Cost ${kes(it)}") }
                                Note(listOfNotNull(p.barcode, p.sku?.let { "SKU $it" }, p.categoryName).joinToString(" · "))
                                p.barcodes?.forEach { b -> Note("${b.code}: ${b.label ?: "pack"} of ${qty(b.units)}") }
                                if (p.trackStock) {
                                    Section("Stock")
                                    setup?.branches?.filter { it.active }?.forEach { b ->
                                        Row(Modifier.fillMaxWidth()) {
                                            Text(b.name + if (b.id == branch?.id) " (here)" else "", Modifier.weight(1f), fontWeight = if (b.id == branch?.id) FontWeight.Bold else FontWeight.Normal)
                                            val q = p.heldAt(b.id)
                                            Text(amount(q, p.unit), color = if (q <= 0) Bad else MaterialTheme.colorScheme.onSurface)
                                        }
                                    }
                                } else {
                                    Note("Its stock isn't counted.")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
