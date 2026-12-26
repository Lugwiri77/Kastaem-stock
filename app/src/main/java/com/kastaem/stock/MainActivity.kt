package com.kastaem.stock

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.kastaem.stock.data.CountQueue
import com.kastaem.stock.data.ServerConfig
import com.kastaem.stock.data.StockSession
import com.kastaem.stock.scan.HardwareScanner
import com.kastaem.stock.ui.CountScreen
import com.kastaem.stock.ui.Feedback
import com.kastaem.stock.ui.HomeScreen
import com.kastaem.stock.ui.LabelsScreen
import com.kastaem.stock.ui.LocalFeedback
import com.kastaem.stock.ui.LocalScanner
import com.kastaem.stock.ui.LoginScreen
import com.kastaem.stock.ui.LookUpScreen
import com.kastaem.stock.ui.Place
import com.kastaem.stock.ui.IssueScreen
import com.kastaem.stock.ui.ReceiveScreen
import com.kastaem.stock.ui.TransferScreen
import com.kastaem.stock.ui.theme.StockTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * Sign in, pick the branch, then the stock screens. As in Guard: the screen stays on (a
 * scanner is in someone's hand for hours), the trigger is heard only while a scanning
 * screen shows, and there's no navigation library for five screens and a back button.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject lateinit var session: StockSession
    @Inject lateinit var server: ServerConfig
    @Inject lateinit var scanner: HardwareScanner
    @Inject lateinit var feedback: Feedback
    @Inject lateinit var queue: CountQueue

    override fun onResume() {
        super.onResume()
        scanner.start()
        queue.sendNow()
    }

    override fun onPause() {
        scanner.stop()
        super.onPause()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        scanner.onKeyEvent(event) || super.dispatchKeyEvent(event)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        queue.start()
        setContent {
            StockTheme {
                CompositionLocalProvider(LocalScanner provides scanner, LocalFeedback provides feedback) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        var signedIn by remember { mutableStateOf<Boolean?>(null) }
                        var place by rememberSaveable { mutableStateOf(Place.Home) }
                        LaunchedEffect(Unit) {
                            server.prime()
                            session.prime()
                            signedIn = session.session.first() != null
                        }
                        val home = { place = Place.Home }
                        if (signedIn == true && place != Place.Home) BackHandler(onBack = home)
                        when (signedIn) {
                            null -> Unit
                            false -> LoginScreen(onSignedIn = { signedIn = true; place = Place.Home })
                            true -> when (place) {
                                Place.Home -> HomeScreen(onGo = { place = it }, onSignedOut = { signedIn = false })
                                Place.LookUp -> LookUpScreen(home)
                                Place.Receive -> ReceiveScreen(home)
                                Place.Count -> CountScreen(home)
                                Place.Transfers -> TransferScreen(home)
                                Place.Labels -> LabelsScreen(home)
                                Place.Issue -> IssueScreen(home)
                            }
                        }
                    }
                }
            }
        }
    }
}
