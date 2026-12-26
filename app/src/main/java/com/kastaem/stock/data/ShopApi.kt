package com.kastaem.stock.data

import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/**
 * The shop's routes this app uses (backend `src/till/stock.rs`, `buying.rs`, `barcodes.rs`,
 * `scanner.rs`; docs/shop-tools.md). The server checks every permission; the app only hides
 * what the person can't do. Money and quantities come as decimal strings, which Gson reads
 * into Doubles.
 */
interface ShopApi {
    @GET("api/till/shop/setup")
    suspend fun setup(): Setup

    /** What a scanned code is: the product and `scan` (how many it counts as) */
    @GET("api/till/shop/products/find")
    suspend fun find(@Query("code") code: String): Product

    @GET("api/till/shop/products")
    suspend fun products(
        @Query("q") q: String?,
        @Query("branchId") branchId: String?,
        @Query("limit") limit: Int = 30,
    ): Products

    @GET("api/till/shop/scanner/catalog")
    suspend fun catalog(): Catalog

    // Receiving
    @GET("api/till/shop/suppliers")
    suspend fun suppliers(): Suppliers

    @POST("api/till/shop/stock/receive")
    suspend fun receive(@Body body: ReceiveBody): Any

    @GET("api/till/shop/orders")
    suspend fun orders(@Query("status") status: String?): Orders

    @GET("api/till/shop/orders/{id}")
    suspend fun order(@Path("id") id: String): Order

    @POST("api/till/shop/orders/{id}/receive")
    suspend fun receiveOrder(@Path("id") id: String, @Body body: ReceiveOrderBody): Order

    // Counting
    @GET("api/till/shop/counts")
    suspend fun counts(): Counts

    @POST("api/till/shop/counts")
    suspend fun newCount(@Body body: NewCount): Count

    @GET("api/till/shop/counts/{id}")
    suspend fun count(@Path("id") id: String): Count

    @POST("api/till/shop/counts/{id}/scans")
    suspend fun sendScans(@Path("id") id: String, @Body body: ScansBody): ScansAnswer

    @POST("api/till/shop/counts/{id}/finish")
    suspend fun finishCount(@Path("id") id: String, @Body body: Map<String, String> = emptyMap()): Count

    // Transfers
    @GET("api/till/shop/transfers")
    suspend fun transfers(): Transfers

    @POST("api/till/shop/transfers")
    suspend fun newTransfer(@Body body: NewTransfer): Transfer

    @POST("api/till/shop/transfers/{id}/receive")
    suspend fun receiveTransfer(@Path("id") id: String, @Body body: Map<String, String> = emptyMap()): Transfer

    // Labels
    @POST("api/till/shop/products/barcodes/generate")
    suspend fun generate(@Body body: GenerateBody): Generated

    // Issues: stock given out to a department or person (backend `issues.rs`)
    @GET("api/till/shop/issues/to")
    suspend fun issueTo(): IssueTo

    @GET("api/till/shop/issues")
    suspend fun issues(@Query("branchId") branchId: String?, @Query("limit") limit: Int = 30): Issues

    @POST("api/till/shop/issues")
    suspend fun newIssue(@Body body: NewIssue): IssueSummary

    @GET("api/till/shop/issues/{id}")
    suspend fun issue(@Path("id") id: String): Issue

    /** What wasn't used, back into the store it was issued from */
    @POST("api/till/shop/issues/{id}/back")
    suspend fun bringBack(@Path("id") id: String, @Body body: BackBody): Issue
}

data class Branch(val id: String, val name: String, val active: Boolean, val sells: Boolean)
/** stock: receive, count, transfer, labels; issue: give stock out; view: look up only */
data class Can(val admin: Boolean, val manage: Boolean, val cashier: Boolean, val stock: Boolean, val issue: Boolean, val view: Boolean)
data class Me(val id: String, val name: String)
/** A business with the Kastaem till sells; a school or hospital keeps stock only */
data class Org(val kind: String, val name: String, val till: Boolean)
data class Setup(val branches: List<Branch>, val can: Can, val me: Me, val shopName: String?, val org: Org?) {
    val sells: Boolean get() = org?.till ?: true
}

data class StockAt(val branchId: String, val quantity: Double)
data class OtherCode(val id: String?, val code: String, val units: Double, val label: String?)

/** How many a scan counts as: one, a pack's units, or what a scale weighed */
data class Scan(val code: String, val kind: String, val quantity: Double, val label: String?, val priceKes: Double?)

data class Product(
    val id: String,
    val name: String,
    val unit: String,
    val fractional: Boolean,
    val trackStock: Boolean,
    val barcode: String?,
    val sku: String?,
    val sellPrice: Double,
    val costPrice: Double?,
    val categoryName: String?,
    val stock: List<StockAt>?,
    val totalStock: Double?,
    val barcodes: List<OtherCode>?,
    val scan: Scan?,
    /** Kept in batches with expiry dates: receiving asks for the date */
    val tracksExpiry: Boolean = false,
) {
    fun heldAt(branch: String?): Double = stock?.firstOrNull { it.branchId == branch }?.quantity ?: 0.0
}
data class Products(val products: List<Product>)

data class CatalogProduct(
    val id: String,
    val name: String,
    val unit: String,
    val fractional: Boolean,
    val trackStock: Boolean,
    val barcode: String?,
    val sku: String?,
    val plu: String?,
    val sellPrice: Double,
    val barcodes: List<OtherCode>?,
)
data class Catalog(val at: String, val products: List<CatalogProduct>)

data class Supplier(val id: String, val name: String, val active: Boolean?)
data class Suppliers(val suppliers: List<Supplier>)

/** lot and expiresOn (YYYY-MM-DD) for a product that keeps batches; Gson leaves nulls out */
data class ReceiveItem(val productId: String, val quantity: Double, val unitCost: Double?, val lot: String? = null, val expiresOn: String? = null)
data class ReceiveBody(val branchId: String, val supplierId: String?, val supplierRef: String?, val note: String?, val items: List<ReceiveItem>)

data class OrderLine(
    val productId: String,
    val name: String,
    val unit: String,
    val barcode: String?,
    val ordered: Double,
    val received: Double,
    val unitCost: Double,
    val fractional: Boolean,
    val outstanding: Double,
    val tracksExpiry: Boolean = false,
)
data class Order(
    val id: String,
    val number: Long,
    val supplierName: String,
    val branchId: String,
    val branchName: String,
    val status: String,
    val expectedOn: String?,
    val items: Int?,
    val lines: List<OrderLine>?,
)
data class Orders(val orders: List<Order>)
data class ReceiveOrderBody(val supplierRef: String?, val items: List<ReceiveItem>)

data class CountItem(val productId: String, val name: String, val unit: String, val counted: Double, val expected: Double, val difference: Double)
data class Count(
    val id: String,
    val number: Long,
    val branchId: String?,
    val branchName: String,
    val status: String,
    val note: String?,
    val createdAt: String,
    val items: List<CountItem>?,
    val differenceValueKes: Double?,
)
data class CountSummary(val id: String, val number: Long, val branchId: String?, val branchName: String, val status: String, val createdAt: String, val items: Int)
data class Counts(val counts: List<CountSummary>)
data class NewCount(val branchId: String, val note: String?)

data class ScanOut(val id: String, val code: String?, val productId: String?, val quantity: Double, val at: String)
data class ScansBody(val scans: List<ScanOut>, val device: String?)
data class ScanResult(val id: String, val ok: Boolean, val productId: String?, val name: String?, val unit: String?, val added: Double?, val counted: Double?, val error: String?)
data class ScansAnswer(val results: List<ScanResult>, val count: Count)

data class TransferItem(val productId: String, val name: String?, val unit: String?, val quantity: Double)
data class Transfer(
    val id: String,
    val number: Long,
    val fromBranchId: String,
    val fromBranchName: String,
    val toBranchId: String,
    val toBranchName: String,
    val status: String,
    val note: String?,
    val createdAt: String,
    val items: List<TransferItem>,
)
data class Transfers(val transfers: List<Transfer>)
data class QtyItem(val productId: String, val quantity: Double)
data class NewTransfer(val fromBranchId: String, val toBranchId: String, val note: String?, val items: List<QtyItem>)

data class Named(val id: String, val name: String, val departmentId: String? = null)
data class IssueTo(val departments: List<Named>, val staff: List<Named>)
data class NewIssue(val branchId: String, val departmentId: String?, val staffId: String?, val receivedBy: String?, val note: String?, val items: List<QtyItem>)
data class IssueSummary(
    val id: String,
    val number: Long,
    val branchId: String,
    val branchName: String,
    val departmentName: String?,
    val receivedBy: String?,
    val createdAt: String,
    val items: Int,
    val valueKes: Double,
)
data class Issues(val issues: List<IssueSummary>)
data class IssueBatch(val lot: String?, val expiresOn: String?, val quantity: Double)
data class IssueLine(val productId: String, val name: String, val unit: String, val quantity: Double, val returned: Double, val unitCost: Double, val batches: List<IssueBatch>?, val fractional: Boolean = false) {
    val out: Double get() = quantity - returned
}
data class Issue(
    val id: String,
    val number: Long,
    val branchId: String,
    val branchName: String,
    val departmentName: String?,
    val receivedBy: String?,
    val note: String?,
    val byName: String,
    val createdAt: String,
    val valueKes: Double,
    val returnedKes: Double,
    val lines: List<IssueLine>,
)
data class BackBody(val items: List<QtyItem>, val note: String?)

data class GenerateBody(val productIds: List<String>)
data class GeneratedProduct(val id: String, val name: String, val barcode: String)
data class Generated(val generated: Int, val products: List<GeneratedProduct>)
