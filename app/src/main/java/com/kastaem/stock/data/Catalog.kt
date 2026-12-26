package com.kastaem.stock.data

import android.content.Context
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The shop's products and their codes, kept on the device so a scan can be named while
 * there's no signal (counting in a storeroom). Only for showing: the server works out
 * every scan again when it arrives.
 */
@Singleton
class CatalogCache @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val api: ShopApi,
    private val gson: Gson,
) {
    private val file get() = File(context.filesDir, "catalog.json")

    private val _catalog = MutableStateFlow<Catalog?>(null)
    val catalog: StateFlow<Catalog?> = _catalog.asStateFlow()

    private var byCode: Map<String, Pair<CatalogProduct, Double>> = emptyMap()

    suspend fun load() = withContext(Dispatchers.IO) {
        if (_catalog.value == null && file.exists()) {
            runCatching { gson.fromJson(file.readText(), Catalog::class.java) }.getOrNull()?.let(::use)
        }
    }

    /** Fetched again (when online); the copy on the device stays if it fails */
    suspend fun refresh(): Result<Catalog> = withContext(Dispatchers.IO) {
        runCatching { api.catalog() }.onSuccess { c ->
            use(c)
            runCatching { file.writeText(gson.toJson(c)) }
        }
    }

    /** What a code is, as far as the device knows: the product and how many it counts as */
    fun lookup(code: String): Pair<CatalogProduct, Double>? =
        byCode[code] ?: upcTwin(code)?.let { byCode[it] } ?: byCode["sku:" + code.lowercase()]

    /** A UPC-A (12 digits) is the EAN-13 with a leading 0: either may be saved or read */
    private fun upcTwin(code: String): String? = when {
        code.length == 12 && code.all(Char::isDigit) -> "0$code"
        code.length == 13 && code.startsWith('0') && code.all(Char::isDigit) -> code.substring(1)
        else -> null
    }

    fun product(id: String): CatalogProduct? = _catalog.value?.products?.firstOrNull { it.id == id }

    fun clear() {
        _catalog.value = null
        byCode = emptyMap()
        file.delete()
    }

    private fun use(c: Catalog) {
        val m = HashMap<String, Pair<CatalogProduct, Double>>()
        for (p in c.products) {
            p.sku?.let { m["sku:" + it.lowercase()] = p to 1.0 }
            p.barcodes?.forEach { m[it.code] = p to it.units }
            p.barcode?.let { m[it] = p to 1.0 }
        }
        byCode = m
        _catalog.value = c
    }
}
