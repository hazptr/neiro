package neiro

import io.mockk.unmockkAll
import org.junit.jupiter.api.extension.AfterAllCallback
import org.junit.jupiter.api.extension.ExtensionContext

/**
 * Takes back what a class mocked of the app's objects and statics once all of its tests are over, for every class
 * (`junit-platform.properties`). So a test needn't: each time one is mocked or taken back its class is compiled anew,
 * while mocking it again only forgets the answers of the test before.
 */
class UnmockAfterClass : AfterAllCallback {
    override fun afterAll(context: ExtensionContext) = unmockkAll()
}
