package vn.tuivoz.app

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.rules.TestRule

/** Resume effects on the UI test clock after I/O. Selection and scrolling rely on immediate dispatch. */
@Target(AnnotationTarget.FUNCTION)
internal annotation class QueueEffects

@OptIn(ExperimentalTestApi::class)
internal fun composeTestRule(bind: (ComposeContentTestRule) -> Unit) = TestRule { base, description ->
    val rule = if (description.getAnnotation(QueueEffects::class.java) != null) {
        createComposeRule(effectContext = StandardTestDispatcher())
    } else createComposeRule()
    bind(rule)
    rule.apply(base, description)
}
