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
import com.sun.jna.Platform
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.java.Java
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.Serializable
import music.discovery.USER_AGENT
import music.discovery.awards.AwardRunWorker
import music.discovery.credential.MacKeychain
import music.discovery.provider.MetaBrainzClient
import music.discovery.provider.OpenDiscovery
import music.discovery.provider.RecordingCodeLookup
import java.awt.Component
import java.time.Instant

fun main() =
    application {
        Window(onCloseRequest = ::exitApplication, title = "Music Discovery") {
            val lifecycle = remember { LifecycleRegistry() }
            val engine = remember { Java.create() }
            val discovery = remember { MetaBrainzClient(engine, USER_AGENT) }
            val lastFm = remember { desktopLastFm(window, engine) }
            val appScope = remember { CoroutineScope(SupervisorJob() + Dispatchers.IO) }
            val spotify = remember { desktopSpotify(window, engine) }
            val transfer = remember { desktopLastFmTransfer(window, engine) }
            val spotifyDraft = remember { SpotifyAwardDraftShelf() }
            val root =
                remember {
                    DesktopRoot(
                        DefaultComponentContext(lifecycle),
                        DesktopDiscoveryFiles(window),
                        discovery,
                        DesktopDraftStore(desktopDatabasePath()),
                        lastFm,
                        SpotifyPorts(
                            spotify,
                            AppendPorts(DesktopSpotifyAppend(desktopDatabasePath(), spotify, engine), appScope),
                            CatalogPorts(DesktopSpotifyCatalog(engine, spotify), discovery),
                            CreatePorts(DesktopSpotifyCreate(desktopDatabasePath(), engine, spotify), appScope),
                            draftShelf = spotifyDraft,
                        ),
                        recipePorts(window, engine, lastFm, appScope),
                        transfer = TransferPorts(transfer, appScope),
                    )
                }
            DisposableEffect(root) {
                lifecycle.resume()
                onDispose {
                    lifecycle.destroy()
                    appScope.cancel()
                    lastFm.close()
                    transfer.close()
                    spotify.close()
                    discovery.close()
                    engine.close()
                }
            }
            MaterialTheme { desktopContent(root) }
        }
    }

private fun desktopLastFm(
    window: Component,
    engine: HttpClientEngine,
): LastFmConnections {
    val storage = if (Platform.isMac()) KeyStorage.MacKeychain else KeyStorage.SessionOnly
    return LastFmConnections(
        desktopDatabasePath(),
        MacKeychain(),
        LastFmKeyDialog(window),
        LastFmCredentialProbe(engine),
        storage,
    )
}

private fun recipePorts(
    window: Component,
    engine: HttpClientEngine,
    lastFm: LastFmConnections,
    scope: CoroutineScope,
): RecipePorts {
    val path = desktopDatabasePath()
    val worker = AwardRunWorker(scope, DesktopAwardJournal(path), DesktopAwardPlanProvider(lastFm, engine))
    val online = RecipeOnline.Available(worker, DesktopAwardZipFile(window))
    return RecipePorts(DesktopRecipeArchiveFile(window), DesktopRecipeLibrary(path), online)
}

private fun desktopSpotify(
    window: Component,
    engine: HttpClientEngine,
): SpotifyLinkService {
    val storage = if (Platform.isMac()) KeyStorage.MacKeychain else KeyStorage.SessionOnly
    return SpotifyLinkService(
        desktopDatabasePath(),
        MacKeychain(),
        SpotifyClientIdDialog(window),
        DesktopSpotifyAuth(engine),
        storage,
    )
}

private fun desktopLastFmTransfer(
    window: Component,
    engine: HttpClientEngine,
): DesktopLastFmTransfer {
    val storage = if (Platform.isMac()) KeyStorage.MacKeychain else KeyStorage.SessionOnly
    val library = desktopDatabasePath()
    return DesktopLastFmTransfer(
        window,
        engine,
        LastFmTransferAccess(library, MacKeychain(), storage),
        storage,
        library.resolveSibling("last-fm-transfer.sqlite"),
    )
}

@Serializable
internal enum class Route {
    Discovery,
    Integrations,
    Recipes,
    SpotifyAppend,
    SpotifyCatalog,
    SpotifyCreate,
    LastFmTransfer,
}

internal data class TransferPorts(
    val actions: LastFmTransferActions,
    val scope: CoroutineScope,
)

internal data class RecipePorts(
    val file: RecipeArchiveFile,
    val library: RecipeLibrary,
    val online: RecipeOnline = RecipeOnline.Disabled,
)

internal data class AppendPorts(
    val actions: SpotifyAppendActions,
    val scope: CoroutineScope,
)

internal data class CreatePorts(
    val actions: SpotifyCreateActions,
    val scope: CoroutineScope,
)

internal data class CatalogPorts(
    val spotify: SpotifyCatalogActions,
    val musicBrainz: RecordingCodeLookup,
)

internal data class SpotifyPorts(
    val link: SpotifyActions,
    val append: AppendPorts? = null,
    val catalog: CatalogPorts? = null,
    val create: CreatePorts? = null,
    val draftShelf: SpotifyAwardDraftShelf? = null,
)

internal sealed interface DesktopChild {
    data class LastFmTransfer(
        val component: LastFmTransferComponent,
    ) : DesktopChild

    data class Create(
        val component: SpotifyCreateComponent,
    ) : DesktopChild

    data class Catalog(
        val component: SpotifyCatalogComponent,
    ) : DesktopChild

    data class Append(
        val component: SpotifyAppendComponent,
    ) : DesktopChild

    data class Discovery(
        val component: DiscoveryComponent,
    ) : DesktopChild

    data class Integrations(
        val component: LastFmComponent,
        val spotify: SpotifyLinkComponent,
    ) : DesktopChild

    data class Recipes(
        val component: RecipeEditorComponent,
    ) : DesktopChild
}

internal class DesktopRoot(
    context: ComponentContext,
    files: DiscoveryFiles,
    discovery: OpenDiscovery,
    drafts: DraftStore,
    lastFm: LastFmActions,
    spotify: SpotifyPorts,
    recipes: RecipePorts,
    now: () -> Instant = Instant::now,
    transfer: TransferPorts? = null,
) {
    val hasTransfer = transfer != null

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
                    val lastFmScreen = LastFmComponent(childContext, lastFm)
                    val spotifyScreen = SpotifyLinkComponent(childContext, spotify.link)
                    DesktopChild.Integrations(lastFmScreen, spotifyScreen)
                }

                Route.SpotifyAppend -> {
                    val ports = requireNotNull(spotify.append)
                    val component = SpotifyAppendComponent(childContext, ports.actions, ports.scope, spotify.draftShelf)
                    DesktopChild.Append(component)
                }

                Route.SpotifyCatalog -> {
                    val ports = requireNotNull(spotify.catalog)
                    val component =
                        SpotifyCatalogComponent(
                            childContext,
                            ports.spotify,
                            ports.musicBrainz,
                            spotify.draftShelf,
                        )
                    DesktopChild.Catalog(component)
                }

                Route.SpotifyCreate -> {
                    val ports = requireNotNull(spotify.create)
                    DesktopChild.Create(SpotifyCreateComponent(childContext, ports.actions, ports.scope))
                }

                Route.LastFmTransfer -> {
                    val ports = requireNotNull(transfer)
                    DesktopChild.LastFmTransfer(LastFmTransferComponent(childContext, ports.actions, ports.scope))
                }

                Route.Recipes -> {
                    val editor =
                        RecipeEditorComponent(
                            childContext,
                            recipes.file,
                            recipes.library,
                            recipes.online,
                            spotify.draftShelf,
                        )
                    DesktopChild.Recipes(editor)
                }
            }
        }

    fun showIntegrations() = navigation.pushNew(Route.Integrations)

    fun showRecipes() = navigation.pushNew(Route.Recipes)

    fun showSpotifyAppend() = navigation.pushNew(Route.SpotifyAppend)

    fun showSpotifyCatalog() = navigation.pushNew(Route.SpotifyCatalog)

    fun showLastFmTransfer() = navigation.pushNew(Route.LastFmTransfer)

    fun showSpotifyCreate() = navigation.pushNew(Route.SpotifyCreate)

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
                OutlinedButton(onClick = root::showRecipes) { Text(desktopText("recipes")) }
                discoveryContent(child.component)
            }

            is DesktopChild.Integrations -> {
                OutlinedButton(onClick = root::backToDiscovery) { Text(desktopText("backToDiscovery")) }
                lastFmContent(child.component)
                spotifyLink(child.spotify)
                if (root.hasTransfer) {
                    OutlinedButton(onClick = root::showLastFmTransfer) { Text(desktopText("lfTransferOpen")) }
                }
                OutlinedButton(onClick = root::showSpotifyCatalog) { Text(desktopText("spotifyCatalog")) }
                OutlinedButton(onClick = root::showSpotifyCreate) { Text(desktopText("spotifyCreate")) }
                OutlinedButton(onClick = root::showSpotifyAppend) { Text(desktopText("spotifyAppend")) }
            }

            is DesktopChild.LastFmTransfer -> {
                OutlinedButton(onClick = root::backToDiscovery) { Text(desktopText("backToDiscovery")) }
                lastFmTransferView(child.component)
            }

            is DesktopChild.Append -> {
                OutlinedButton(onClick = root::backToDiscovery) { Text(desktopText("spotifyAppendBack")) }
                spotifyAppend(child.component)
            }

            is DesktopChild.Catalog -> {
                OutlinedButton(onClick = root::backToDiscovery) { Text(desktopText("spotifyAppendBack")) }
                spotifyCatalog(child.component)
            }

            is DesktopChild.Create -> {
                OutlinedButton(onClick = root::backToDiscovery) { Text(desktopText("spotifyAppendBack")) }
                spotifyCreate(child.component)
            }

            is DesktopChild.Recipes -> {
                OutlinedButton(onClick = root::backToDiscovery) { Text(desktopText("backToDiscovery")) }
                recipeEditor(child.component)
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
