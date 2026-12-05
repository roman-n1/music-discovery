package music.discovery.desktop

import actron.compose.collectAsUiState
import actron.decompose.retainedMachine
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.Button
import androidx.compose.material.MaterialTheme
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
import com.arkivanov.decompose.router.stack.replaceAll
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import kotlinx.serialization.Serializable
import java.util.ResourceBundle

fun main() =
    application {
        Window(onCloseRequest = ::exitApplication, title = "Music Discovery") {
            val lifecycle = remember { LifecycleRegistry() }
            val root = remember { DesktopRoot(DefaultComponentContext(lifecycle), DemoPreview()) }
            DisposableEffect(lifecycle) {
                lifecycle.resume()
                onDispose { lifecycle.destroy() }
            }
            MaterialTheme { desktopContent(root) }
        }
    }

@Serializable
private enum class Route { Demo, Integrations }

private sealed interface Child {
    data class Demo(
        val component: PreviewComponent,
    ) : Child

    data object Integrations : Child
}

private class DesktopRoot(
    context: ComponentContext,
    preview: OfflinePreview,
) {
    private val navigation = StackNavigation<Route>()

    val stack =
        context.childStack(
            source = navigation,
            serializer = Route.serializer(),
            initialConfiguration = Route.Demo,
        ) { route, childContext ->
            when (route) {
                Route.Demo -> Child.Demo(PreviewComponent(childContext, preview))
                Route.Integrations -> Child.Integrations
            }
        }

    fun open(route: Route) = navigation.replaceAll(route)
}

private class PreviewComponent(
    context: ComponentContext,
    source: OfflinePreview,
) {
    private val store =
        context.retainedMachine(
            key = "offline-preview",
            machine = previewMachine(source),
            initial = PreviewState.Empty,
        )

    val state = store.state

    fun dispatch(action: PreviewAction) {
        store.dispatch(action)
    }
}

private val strings = ResourceBundle.getBundle("desktop")

private fun label(key: String): String = strings.getString(key)

@Composable
private fun desktopContent(root: DesktopRoot) {
    val stack by root.stack.subscribeAsState()
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { root.open(Route.Demo) }) { Text(label("demo")) }
            Button(onClick = { root.open(Route.Integrations) }) { Text(label("integrations")) }
        }
        when (val child = stack.active.instance) {
            is Child.Demo -> previewContent(child.component)
            Child.Integrations -> Text(label("offlineOnly"))
        }
    }
}

@Composable
private fun previewContent(component: PreviewComponent) {
    val snapshot by component.state.collectAsUiState()
    val view = snapshot.context.toView()
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label("syntheticNotice"))
        Text(label(view.statusKey))
        view.playlists.forEach { Text(it) }
        SelectionContainer { view.exportPaths.forEach { Text(it) } }
        view.actions.forEach { (title, action) ->
            Button(onClick = { component.dispatch(action) }) { Text(label(title)) }
        }
    }
}

private data class PreviewView(
    val statusKey: String,
    val playlists: List<String> = emptyList(),
    val exportPaths: List<String> = emptyList(),
    val actions: List<Pair<String, PreviewAction>> = emptyList(),
)

private val generateButton = "generate" to PreviewAction.Generate

private fun PreviewState.toView(): PreviewView =
    when (this) {
        PreviewState.Empty -> {
            PreviewView("readyToGenerate", actions = listOf(generateButton))
        }

        PreviewState.Loading -> {
            PreviewView("generating", actions = listOf("cancel" to PreviewAction.Cancel))
        }

        PreviewState.Unavailable -> {
            PreviewView("readFailed", actions = listOf(generateButton))
        }

        is PreviewState.Saving -> {
            PreviewView("saving")
        }

        is PreviewState.Ready -> {
            val lines = plan.playlists.flatMap { listOf(it.title) + it.tracks.map { pick -> pick.recording.title } }
            val actions =
                if (plan.partial) listOf(generateButton) else listOf(generateButton, "save" to PreviewAction.Save)
            when (val result = export) {
                ExportStatus.NotSaved -> {
                    PreviewView("preview", lines, actions = actions)
                }

                ExportStatus.Failed -> {
                    PreviewView("saveFailed", lines, actions = actions)
                }

                is ExportStatus.Saved -> {
                    PreviewView("saved", lines, exportPaths = listOf(result.path), actions = actions)
                }
            }
        }
    }
