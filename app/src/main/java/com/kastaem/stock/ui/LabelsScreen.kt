package com.kastaem.stock.ui

import android.annotation.SuppressLint
import android.content.Context
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kastaem.stock.data.GenerateBody
import com.kastaem.stock.data.Product
import com.kastaem.stock.data.ShopApi
import com.kastaem.stock.data.ShopRepo
import com.kastaem.stock.data.say
import com.kastaem.stock.scan.Barcode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LabelRow(val product: Product, val copies: Int)

@HiltViewModel
class LabelsViewModel @Inject constructor(private val api: ShopApi, val shop: ShopRepo, private val fb: Feedback) : ViewModel() {
    private val _rows = MutableStateFlow<List<LabelRow>>(emptyList())
    val rows = _rows.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    val sheet = MutableStateFlow(true)
    val price = MutableStateFlow(true)

    /** A scan adds a label (scanning again, another); a name typed is searched */
    fun code(c: String) = viewModelScope.launch {
        runCatching { api.find(c) }.onSuccess { add(it); fb.ok() }.onFailure { e ->
            val byName = runCatching { api.products(c, null, 5).products }.getOrDefault(emptyList())
            if (byName.size == 1) { add(byName[0]); fb.ok() } else { _error.value = if (byName.size > 1) "Several products match \"$c\": type more of the name." else e.say(); fb.bad() }
        }
    }

    private fun add(p: Product) {
        _error.value = null
        val i = _rows.value.indexOfFirst { it.product.id == p.id }
        _rows.value = if (i >= 0) _rows.value.mapIndexed { j, r -> if (j == i) r.copy(copies = r.copies + 1) else r } else _rows.value + LabelRow(p, 1)
    }

    fun copies(id: String, n: Int) { _rows.value = _rows.value.map { if (it.product.id == id) it.copy(copies = n.coerceIn(0, 500)) else it }.filter { it.copies > 0 } }

    /** Gives barcodes to those without (Kastaem's own, 20…), then prints */
    fun print(context: Context) = viewModelScope.launch {
        val none = _rows.value.filter { it.product.barcode == null }.map { it.product.id }
        val made = if (none.isEmpty()) emptyMap() else runCatching { api.generate(GenerateBody(none)).products.associate { it.id to it.barcode } }
            .getOrElse { _error.value = it.say(); return@launch }
        _rows.value = _rows.value.map { r -> made[r.product.id]?.let { r.copy(product = r.product.copy(barcode = it)) } ?: r }
        val items = _rows.value.flatMap { r -> List(r.copies) { r.product } }.filter { it.barcode != null }
        Labels.print(context, shop.setup.value?.shopName.orEmpty(), items, sheet.value, price.value)
    }
}

/** Labels as a page for Android's printing, the same layout as the desktop's */
object Labels {
    // Kept until the print job has the page, or the WebView is collected mid-print
    @SuppressLint("StaticFieldLeak")
    private var view: WebView? = null

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun html(shop: String, items: List<Product>, sheet: Boolean, price: Boolean): String {
        val one = items.joinToString("") { p ->
            "<div class=\"l\">${if (shop.isNotBlank()) "<div class=\"s\">${esc(shop)}</div>" else ""}<div class=\"n\">${esc(p.name)}</div>" +
                (if (price && p.sellPrice > 0) "<div class=\"p\">${esc(kes(p.sellPrice))}</div>" else "") +
                "<div class=\"b\">${Barcode.svg(p.barcode!!)}</div><div class=\"c\">${esc(p.barcode)}</div></div>"
        }
        val page = if (sheet) "@page{size:A4;margin:0}body{display:grid;grid-template-columns:repeat(3,70mm);grid-auto-rows:37.125mm}.l{padding:2.5mm 4mm}"
        else "@page{size:50mm 30mm;margin:0}.l{width:50mm;height:30mm;padding:1.5mm 2.5mm;page-break-after:always}"
        return "<!doctype html><html><head><meta charset=\"utf-8\"><style>*{box-sizing:border-box}body{margin:0;font-family:sans-serif;color:#000}" +
            ".l{overflow:hidden;display:flex;flex-direction:column;justify-content:center;text-align:center;break-inside:avoid}" +
            ".s{font-size:7pt;color:#333}.n{font-size:8.5pt;line-height:1.15;max-height:2.3em;overflow:hidden}.p{font-size:11pt;font-weight:700}" +
            ".b{height:${if (sheet) "13mm" else "11mm"};margin-top:1mm}.b svg{width:100%;height:100%;display:block}.c{font-family:monospace;font-size:7.5pt;letter-spacing:.5px}" +
            "$page</style></head><body>$one</body></html>"
    }

    fun print(context: Context, shop: String, items: List<Product>, sheet: Boolean, price: Boolean) {
        val w = WebView(context)
        view = w
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String?) {
                val pm = context.getSystemService(PrintManager::class.java) ?: return
                val media = if (sheet) PrintAttributes.MediaSize.ISO_A4 else PrintAttributes.MediaSize("kastaem_50x30", "50 × 30 mm label", 1969, 1181)
                pm.print("Kastaem labels", v.createPrintDocumentAdapter("Kastaem labels"), PrintAttributes.Builder().setMediaSize(media).setMinMargins(PrintAttributes.Margins.NO_MARGINS).build())
                view = null
            }
        }
        w.loadDataWithBaseURL(null, html(shop, items, sheet, price), "text/html", "utf-8", null)
    }
}

@Composable
fun LabelsScreen(onBack: () -> Unit, vm: LabelsViewModel = hiltViewModel()) {
    val rows by vm.rows.collectAsState()
    val error by vm.error.collectAsState()
    val sheet by vm.sheet.collectAsState()
    val price by vm.price.collectAsState()
    val context = LocalContext.current
    val total = rows.sumOf { it.copies }
    Scaffold(topBar = { Bar("Labels", null, onBack) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize(), verticalArrangement = Gap) {
            ScanInput(vm::code, hint = "Scan, or type a code or name")
            Note("Each scan is one more label. Products with no barcode get one of Kastaem's (starting 20) when printed.")
            error?.let { Banner(it, Bad) }
            LazyColumn(Modifier.weight(1f), verticalArrangement = Gap) {
                items(rows.size) { i ->
                    val r = rows[i]
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(r.product.name); Note(r.product.barcode ?: "Barcode made when printed") }
                        OutlinedTextField(
                            r.copies.toString(), { vm.copies(r.product.id, it.filter(Char::isDigit).toIntOrNull() ?: 0) },
                            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.width(80.dp),
                        )
                        TextButton(onClick = { vm.copies(r.product.id, 0) }) { Text("Remove") }
                    }
                }
            }
            Row(horizontalArrangement = Gap) {
                FilterChip(selected = sheet, onClick = { vm.sheet.value = true }, label = { Text("A4 sheet (24)") })
                FilterChip(selected = !sheet, onClick = { vm.sheet.value = false }, label = { Text("Label printer 50×30") })
            }
            if (vm.shop.setup.collectAsState().value?.sells != false) {
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(price, { vm.price.value = it }); Text("Show the price") }
            }
            Button(enabled = total > 0, onClick = { vm.print(context) }, modifier = Modifier.fillMaxWidth()) { Text("Print $total label${if (total == 1) "" else "s"}") }
        }
    }
}
