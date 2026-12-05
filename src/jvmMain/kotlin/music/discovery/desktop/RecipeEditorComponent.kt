package music.discovery.desktop

import actron.compose.collectAsUiState
import actron.core.Action
import actron.decompose.retainedMachine
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.Button
import androidx.compose.material.OutlinedTextField
import androidx.compose.material.Text
import androidx.compose.material.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.arkivanov.decompose.ComponentContext
import music.discovery.recipes.CategoryAction

internal class RecipeEditorComponent(
    context: ComponentContext,
    file: RecipeArchiveFile,
    library: RecipeLibrary,
    private val online: RecipeOnline,
    private val draftShelf: SpotifyAwardDraftShelf? = null,
) {
    private val store =
        context.retainedMachine(
            key = "desktop-award-recipes",
            machine = recipeEditorMachine(file, library, online, draftShelf),
            initial = EditorPhase.Ready(),
        )

    val state = store.state

    fun view(phase: EditorPhase): RecipeEditorView = phase.toRecipeView(online, draftShelf != null)

    fun dispatch(action: Action) {
        store.dispatch(action)
    }
}

@Composable
internal fun recipeEditor(component: RecipeEditorComponent) {
    val snapshot by component.state.collectAsUiState()
    when (val view = component.view(snapshot.context)) {
        is RecipeEditorView.Message -> {
            Text(view.detail)
            recipeControls(view.buttons, component)
        }

        is RecipeEditorView.Overview -> {
            Text(view.detail)
            SelectionContainer { Column { view.lines.forEach { Text(it) } } }
            recipeControls(view.buttons, component)
        }

        is RecipeEditorView.Draft -> {
            Text(view.detail)
            OutlinedTextField(
                value = view.title,
                onValueChange = { component.dispatch(RecipeEdit.Title(it)) },
                label = { Text(desktopText("recipeTitle")) },
            )
            view.hints.forEach { Text(it) }
            recipeControls(view.buttons, component)
            view.rows.forEach { row -> recipeRow(row, component) }
        }
    }
}

@Composable
private fun recipeControls(
    controls: List<RecipeControl>,
    component: RecipeEditorComponent,
) {
    controls.forEach { control ->
        Button(onClick = { component.dispatch(control.action) }) { Text(control.caption) }
    }
}

@Composable
private fun recipeRow(
    row: RecipeRowView,
    component: RecipeEditorComponent,
) {
    Row(Modifier.padding(start = (row.indent * 16).dp)) {
        when (val ability = row.availability) {
            is CategoryAction.Toggle -> {
                TriStateCheckbox(row.state, onClick = { component.dispatch(RecipeEdit.Toggle(ability.id)) })
                Text(row.label)
            }

            is CategoryAction.ParentExcluded -> {
                TriStateCheckbox(row.state, onClick = null, enabled = false)
                Text(row.label)
            }
        }
    }
}
