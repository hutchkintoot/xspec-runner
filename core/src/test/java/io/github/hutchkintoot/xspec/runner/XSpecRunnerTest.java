package io.github.hutchkintoot.xspec.runner;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.trans.XPathException;
import org.junit.jupiter.api.Test;

class XSpecRunnerTest {

    @Test
    void saxonErrorsAreExpected() {
        assertFalse(XSpecRunner.unexpected(new XPathException("static error")));
        assertFalse(XSpecRunner.unexpected(new SaxonApiException(new XPathException("dynamic error"))));
        assertFalse(XSpecRunner.unexpected(new SaxonApiException("compile error")));
    }

    @Test
    void jvmExceptionsAreUnexpected() {
        assertTrue(XSpecRunner.unexpected(new ArrayStoreException("arraycopy: element type mismatch")));
        assertTrue(XSpecRunner.unexpected(new SaxonApiException(new ArrayStoreException("mismatch"))));
        assertTrue(XSpecRunner.unexpected(
                new SaxonApiException(new XPathException(new NullPointerException("boom")))));
        assertTrue(XSpecRunner.unexpected(new NoClassDefFoundError("x/Y")));
    }
}
