package music.discovery.desktop

import actron.compose.collectAsUiState
import actron.decompose.retainedMachine
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
import androidx.compose.material.OutlinedButton
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.arkivanov.decompose.ComponentContext
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.decompose.extensions.compose.subscribeAsState
import com.arkivanov.decompose.router.stack.StackNavigation
import com.arkivanov.decompose.router.stack.childStack
import com.arkivanov.decompose.router.stack.pop
import com.arkivanov.decompose.router.stack.pushNew
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import io.ktor.client.engine.java.Java
import kotlinx.serialization.Serializable
import music.discovery.USER_AGENT
import music.discovery.provider.MetaBrainzClient
import music.discovery.provider.OpenDiscovery
import java.time.Instant

fun main() =
    application {
        Window(onCloseRequest = ::exitApplication, title = "Music Discovery") {
            val lifecycle = remember { LifecycleRegistry() }
            val engine = remember { Java.create() }
            val discovery = remember { MetaBrainzClient(engine, USER_AGENT) }
            val root =
                remember {
                    DesktopRoot(
                        DefaultComponentContext(lifecycle),
                        DesktopDiscoveryFiles(window),
                        discovery,
                        DesktopDraftStore(desktopDatabasePath()),
                    )
                }
            DisposableEffect(root) {
                lifecycle.resume()
                onDispose {
                    lifecycle.destroy()
                    discovery.close()
                    engine.close()
                }
            }
            MaterialTheme { desktopContent(root) }
        }
    }

@Serializable
internal enum class Route { Discovery, Integrations }

internal sealed interface DesktopChild {
    data class Discovery(
        val component: DiscoveryComponent,
    ) : DesktopChild

    data object Integrations : DesktopChild
}

internal class DesktopRoot(
    context: ComponentContext,
    files: DiscoveryFiles,
    discovery: OpenDiscovery,
    drafts: DraftStore,
    now: () -> Instant = Instant::now,
) {
    private val navigation = StackNavigation<Route>()

    val stack =
        context.childStack(
            source = navigation,
            serializer = Route.serializer(),
            initialConfiguration = Route.Discovery,
        ) { route, childContext ->
            when (route) {
                Route.Discovery -> {
                    val component = DiscoveryComponent(childContext, files, discovery, drafts, now)
                    DesktopChild.Discovery(component)
                }

                Route.Integrations -> {
                    DesktopChild.Integrations
                }
            }
        }

    fun showIntegrations() = navigation.pushNew(Route.Integrations)

    fun backToDiscovery() = navigation.pop()
}

internal class DiscoveryComponent(
    context: ComponentContext,
    files: DiscoveryFiles,
    discovery: OpenDiscovery,
    drafts: DraftStore,
    now: () -> Instant,
) {
    private val store =
        context.retainedMachine(
            key = "desktop-online-discovery",
            machine = discoveryMachine(files, discovery, drafts, now),
            initial = DiscoveryState.Start,
        )

    val state = store.state

    fun dispatch(action: DiscoveryAction) {
        store.dispatch(action)
    }
}

@Composable
private fun desktopContent(root: DesktopRoot) {
    val stack by root.stack.subscribeAsState()
    Column(
        Modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when (val child = stack.active.instance) {
            is DesktopChild.Discovery -> {
                OutlinedButton(onClick = root::showIntegrations) { Text(desktopText("integrations")) }
                discoveryContent(child.component)
            }

            DesktopChild.Integrations -> {
                OutlinedButton(onClick = root::backToDiscovery) { Text(desktopText("backToDiscovery")) }
                Text(desktopText("integrationStatus"))
            }
        }
    }
}

@Composable
private fun discoveryContent(component: DiscoveryComponent) {
    val snapshot by component.state.collectAsUiState()
    val view = snapshot.context.toView()
    Text(view.heading, style = MaterialTheme.typography.h5)
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            view.details.forEach { Text(it) }
        }
    }
    view.buttons.forEach { item ->
        Button(onClick = { component.dispatch(item.action) }) { Text(item.label) }
    }
}
