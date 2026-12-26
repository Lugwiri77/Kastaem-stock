package com.kastaem.stock.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Outbox
import androidx.compose.material.icons.filled.LocalShipping
import androidx.compose.material.icons.filled.MoveDown
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.hilt.navigation.compose.hiltViewModel
import com.kastaem.stock.data.Branch
import com.kastaem.stock.data.CatalogCache
import com.kastaem.stock.data.CountQueue
import com.kastaem.stock.data.ShopRepo
import com.kastaem.stock.data.StockSession
import com.kastaem.stock.data.isSignedOut
import com.kastaem.stock.data.say
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class Place { Home, LookUp, Receive, Count, Transfers, Labels, Issue }

@HiltViewModel
class HomeViewModel @Inject constructor(
    val shop: ShopRepo,
    private val session: StockSession,
    private val catalog: CatalogCache,
    val queue: CountQueue,
) : ViewModel() {
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _loading = MutableStateFlow(false)
    val loading = _loading.asStateFlow()

    fun load(onSignedOut: () -> Unit) = viewModelScope.launch {
        _loading.value = true
        catalog.load()
        shop.load()
            .onSuccess { _error.value = null; catalog.refresh() }
            .onFailure {
                if (it.isSignedOut()) { signOut(onSignedOut); return@launch }
                _error.value = it.say()
            }
        _loading.value = false
    }

    fun pick(b: Branch) = viewModelScope.launch { shop.pick(b) }

    fun signOut(done: () -> Unit) = viewModelScope.launch {
        session.clear()
        shop.clear()
        done()
    }
}

@Composable
fun HomeScreen(onGo: (Place) -> Unit, onSignedOut: () -> Unit, vm: HomeViewModel = hiltViewModel()) {
    val setup by vm.shop.setup.collectAsState()
    val branch by vm.shop.branch.collectAsState()
    val error by vm.error.collectAsState()
    val loading by vm.loading.collectAsState()
    val scans by vm.queue.scans.collectAsState()
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.load(onSignedOut) }

    val s = setup
    Scaffold(topBar = {
        Bar(s?.shopName ?: "Kastaem Stock", subtitle = s?.let { "${it.me.name}${branch?.let { b -> " · ${b.name}" } ?: ""}" }, onBack = null) {
            IconButton(onClick = { vm.signOut(onSignedOut) }) { Icon(Icons.AutoMirrored.Filled.Logout, "Sign out") }
        }
    }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Gap) {
            when {
                s == null && loading -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { CircularProgressIndicator() }
                s == null -> {
                    Banner(error ?: "Couldn't load the shop.", Bad)
                    Button(onClick = { vm.load(onSignedOut) }) { Text("Try again") }
                }
                !s.can.stock && !s.can.admin && !s.can.issue -> {
                    Banner("You need the \"Manage stock\" or \"Issue stock\" permission to use this app. Ask your administrator, then sign in again.", Bad)
                    OutlinedButton(onClick = { vm.signOut(onSignedOut) }) { Text("Sign out") }
                }
                branch == null || picking -> {
                    Text(if (s.sells) "Which branch is this device in?" else "Which store is this device in?", style = MaterialTheme.typography.titleMedium)
                    Note(if (s.sells) "Receiving, counting and labels are for this branch. Change it here any time." else "Receiving, issuing and counting are for this store. Change it here any time.")
                    s.branches.filter { it.active }.forEach { b ->
                        Card(Modifier.fillMaxWidth().clickable { vm.pick(b); picking = false }) {
                            Text(b.name, Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
                        }
                    }
                }
                else -> {
                    error?.let { Banner(it, Bad) }
                    val waiting = scans.count { it.status == "waiting" }
                    if (waiting > 0) Banner("$waiting count scan${if (waiting == 1) "" else "s"} waiting to send. They go as soon as there's a signal.", MaterialTheme.colorScheme.tertiary)
                    val keeps = s.can.stock || s.can.admin
                    val place = if (s.sells) "branch" else "store"
                    Tile(Icons.Default.Search, "Look up", if (s.sells) "Price, codes and stock in every branch" else "Codes and stock in every store") { onGo(Place.LookUp) }
                    if (s.can.issue || keeps) Tile(Icons.Default.Outbox, "Issue", "Give stock out to a department or person") { onGo(Place.Issue) }
                    if (keeps) {
                        Tile(Icons.Default.LocalShipping, "Receive", "A delivery, against an order or not") { onGo(Place.Receive) }
                        Tile(Icons.Default.Checklist, "Count", "Scan the shelves; works without signal") { onGo(Place.Count) }
                        Tile(Icons.Default.MoveDown, "Transfers", "Send stock to a $place, or receive it") { onGo(Place.Transfers) }
                        Tile(Icons.Default.Print, "Labels", "Print barcode labels") { onGo(Place.Labels) }
                    }
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { picking = true }) { Text("This device is in ${branch?.name}: change") }
                }
            }
        }
    }
}

@Composable
private fun Tile(icon: ImageVector, title: String, about: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(16.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Note(about)
            }
        }
    }
}
