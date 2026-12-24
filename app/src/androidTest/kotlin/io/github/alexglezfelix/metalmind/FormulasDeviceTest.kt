package io.github.alexglezfelix.metalmind

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.ratex.RaTeXFontLoader
import io.ratex.RaTeXRenderer
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** RaTeX en el dispositivo: es código nativo, y un fallo suyo cerraría la app en vez de lanzar una excepción. */
@RunWith(AndroidJUnit4::class)
class FormulasDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun compose(vararg latex: String): Formulas = runBlocking {
        FormulaEngine.compose(context, latex.map { FormulaSource(it, display = true) }.toSet(), Color.BLACK)
    }

    @Test
    fun componeLasMismasQueElEscritorio() {
        compose("x") // La primera carga la biblioteca y las fuentes.
        val started = System.nanoTime()
        val formulas = compose(*DESKTOP)
        Log.i(TAG, "${DESKTOP.size} fórmulas en ${(System.nanoTime() - started) / 1_000_000} ms")
        assertEquals(emptyList<String>(), DESKTOP.filter { FormulaSource(it, display = true) !in formulas })
        for (list in formulas.values) {
            val renderer = RaTeXRenderer(list, 40f) { RaTeXFontLoader.getTypeface(it) }
            val bitmap = Bitmap.createBitmap(renderer.widthPx.toInt() + 1, renderer.totalHeightPx.toInt() + 1, Bitmap.Config.ARGB_8888)
            renderer.draw(Canvas(bitmap))
            val pixels = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
            assertTrue("no dibujó nada", pixels.any { it != 0 })
        }
    }

    @Test
    fun loRotoNoSeComponeNiCierraLaApp() {
        val broken = arrayOf("\\frac{a", "\\noexiste{x}", "}", "\\left(", "&", "a\u0000b", "\\begin{pmatrix} a", "x".repeat(20_000))
        assertEquals(emptyMap<FormulaSource, Any>(), compose(*broken))
        // Anidadas de más: o las compone o las rechaza, pero sigue viva.
        for (n in listOf(50, 500, 1500)) {
            compose("{".repeat(n) + "x" + "}".repeat(n), "\\frac{1}{".repeat(n) + "x" + "}".repeat(n), "\\sqrt{".repeat(n) + "x" + "}".repeat(n))
            compose("x^{".repeat(n) + "x" + "}".repeat(n), "\\left(".repeat(n) + "x" + "\\right)".repeat(n), "\\text{".repeat(n) + "x" + "}".repeat(n))
        }
        compose("\\def\\a{\\a\\a}\\a", "\\newcommand{\\b}{\\b}\\b", "\\rule{99999em}{99999em}", "\\kern-99em x")
    }

    @Test
    fun alAzarNuncaCierraLaApp() {
        val pieces = listOf(
            "\\frac", "{", "}", "{x}", "^", "_", "\\sqrt", "[", "]", "\\left", "\\right", "(", ")", "|", "\\begin{pmatrix}", "\\end{pmatrix}", "&", "\\\\",
            "\\begin{cases}", "\\end{cases}", "\\sum", "\\int", "\\text", "ñ", "🎉", "漢", "\\", " ", "\\hat", "\\color{red}", "\\mathbb", "R", "1", "'", "%", "#1", "~", "$", "\\hline",
        )
        val random = Random(20261224)
        repeat(100) { compose(*Array(50) { buildString { repeat(random.nextInt(1, 20)) { append(pieces.random(random)) } } }) }
    }

    private companion object {
        const val TAG = "FormulasDeviceTest"

        /** Las de `spikes/math/src/formulas.rs` de Metalmind. */
        val DESKTOP = arrayOf(
            """\int_{-\infty}^{\infty} e^{-x^2}\,dx = \sqrt{\pi}""",
            """\frac{d}{dx}\int_a^x f(t)\,dt = f(x)""",
            """f(x) = \sum_{n=0}^{\infty} \frac{f^{(n)}(a)}{n!}(x-a)^n""",
            """\sum_{n=1}^{\infty} \frac{1}{n^2} = \frac{\pi^2}{6}""",
            """\lim_{x \to 0} \frac{\sin x}{x} = 1""",
            """\det\begin{pmatrix} a & b & c \\ d & e & f \\ g & h & i \end{pmatrix} = a(ei - fh) - b(di - fg) + c(dh - eg)""",
            """A = \begin{bmatrix} a_{11} & \cdots & a_{1n} \\ \vdots & \ddots & \vdots \\ a_{m1} & \cdots & a_{mn} \end{bmatrix}""",
            """\begin{aligned} (a+b)^2 &= (a+b)(a+b) \\ &= a^2 + 2ab + b^2 \end{aligned}""",
            """|x| = \begin{cases} x & \text{si } x \ge 0 \\ -x & \text{si } x < 0 \end{cases}""",
            """\mathbb{N} \subset \mathbb{Z} \subset \mathbb{Q} \subset \mathbb{R} \subset \mathbb{C}""",
            """\forall \varepsilon > 0\ \exists \delta > 0 : |x - a| < \delta \implies |f(x) - f(a)| < \varepsilon""",
            """e^{i\pi} + 1 = 0""",
            """\iiint_V (\nabla \cdot \mathbf{F})\,dV = \oiint_{\partial V} \mathbf{F} \cdot d\mathbf{S}""",
            """\oint_{\partial S} \mathbf{F} \cdot d\mathbf{r} = \iint_S (\nabla \times \mathbf{F}) \cdot d\mathbf{S}""",
            """(x+y)^n = \sum_{k=0}^{n} \binom{n}{k} x^{n-k} y^k""",
            """\hat{f}(\xi) = \int_{\mathbb{R}} f(x)\, e^{-2\pi i x \xi}\,dx""",
            """f(x) = \frac{1}{\sigma\sqrt{2\pi}} \exp\left( -\frac{(x-\mu)^2}{2\sigma^2} \right)""",
            """\left| \langle u, v \rangle \right|^2 \le \langle u, u \rangle \cdot \langle v, v \rangle""",
            """\underbrace{1 + 2 + \cdots + n}_{n \text{ términos}} = \frac{n(n+1)}{2}""",
            """\frac{\partial u}{\partial t} = \alpha \nabla^2 u""",
            """\begin{CD} A @>f>> B \\ @VgVV @VVhV \\ C @>k>> D \end{CD}""",
            """\begin{array}{ccc} A & \xrightarrow{f} & B \\ \downarrow{\scriptstyle g} & & \downarrow{\scriptstyle h} \\ C & \xrightarrow{k} & D \end{array}""",
        )
    }
}
