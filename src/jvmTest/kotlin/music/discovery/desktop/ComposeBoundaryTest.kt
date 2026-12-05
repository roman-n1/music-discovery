package music.discovery.desktop

import org.jetbrains.kotlin.CoreEnvironmentDeprecation
import org.jetbrains.kotlin.cli.extensionsStorage
import org.jetbrains.kotlin.cli.jvm.compiler.EnvironmentConfigFiles
import org.jetbrains.kotlin.cli.jvm.compiler.KotlinCoreEnvironment
import org.jetbrains.kotlin.com.intellij.openapi.util.Disposer
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtPrefixExpression
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ComposeBoundaryTest {
    @Test
    fun composeFunctionsRenderWithoutBooleanOperators() =
        withParser { parser ->
            val roots = listOf("src/commonMain/kotlin", "src/jvmMain/kotlin")
            val violations =
                roots.flatMap { root ->
                    Files.walk(Path.of(root)).use { paths ->
                        paths
                            .filter { Files.isRegularFile(it) && it.toString().endsWith(".kt") }
                            .toList()
                            .flatMap { file ->
                                parser.collectViolations(Files.readString(file)).map { "$file: $it" }
                            }
                    }
                }
            assertTrue(violations.isEmpty(), violations.joinToString("\n"))
        }

    @Test
    fun guardIgnoresCommentsAndOrdinaryFunctionsButFindsNestedComposeBooleanOperators() =
        withParser { parser ->
            val violations =
                parser.collectViolations(
                    """
                    fun domain(a: Boolean, b: Boolean) = a || b
                    @Composable fun render(flag: Boolean) {
                        // a && b is only a comment
                        Text("a != b")
                        Button(onClick = { if (!flag) finish() }) {}
                        if (flag == false) finish()
                    }
                    """.trimIndent(),
                )
            assertEquals(listOf("!", "=="), violations)
        }
}

private val booleanTokens =
    setOf(
        KtTokens.ANDAND,
        KtTokens.OROR,
        KtTokens.EQEQ,
        KtTokens.EXCLEQ,
        KtTokens.EQEQEQ,
        KtTokens.EXCLEQEQEQ,
        KtTokens.LT,
        KtTokens.GT,
        KtTokens.LTEQ,
        KtTokens.GTEQ,
        KtTokens.IN_KEYWORD,
        KtTokens.NOT_IN,
    )

private fun KtPsiFactory.collectViolations(text: String): List<String> =
    buildList {
        createFile(text).accept(
            object : KtTreeVisitorVoid() {
                private var composeDepth = 0

                override fun visitNamedFunction(function: KtNamedFunction) {
                    val entersCompose = function.annotationEntries.any { it.shortName?.asString() == "Composable" }
                    if (entersCompose) composeDepth++
                    super.visitNamedFunction(function)
                    if (entersCompose) composeDepth--
                }

                override fun visitBinaryExpression(expression: KtBinaryExpression) {
                    if (composeDepth > 0 && expression.operationToken in booleanTokens) {
                        add(expression.operationReference.text)
                    }
                    super.visitBinaryExpression(expression)
                }

                override fun visitPrefixExpression(expression: KtPrefixExpression) {
                    if (composeDepth > 0 && expression.operationToken == KtTokens.EXCL) {
                        add(expression.operationReference.text)
                    }
                    super.visitPrefixExpression(expression)
                }
            },
        )
    }

@OptIn(CoreEnvironmentDeprecation::class, CompilerConfiguration.Internals::class, ExperimentalCompilerApi::class)
private fun withParser(block: (KtPsiFactory) -> Unit) {
    val parent = Disposer.newDisposable()
    try {
        val configuration =
            CompilerConfiguration().apply {
                extensionsStorage = CompilerPluginRegistrar.ExtensionStorage()
            }
        val environment =
            KotlinCoreEnvironment.createForProduction(
                parent,
                configuration,
                EnvironmentConfigFiles.JVM_CONFIG_FILES,
            )
        block(KtPsiFactory(environment.project))
    } finally {
        Disposer.dispose(parent)
    }
}
