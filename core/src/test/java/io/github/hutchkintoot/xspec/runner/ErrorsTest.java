package io.github.hutchkintoot.xspec.runner;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.trans.XPathException;
import org.junit.jupiter.api.Test;

class ErrorsTest {

    @Test
    void saxonErrorsAreExpected() {
        assertFalse(Errors.unexpected(new XPathException("static error")));
        assertFalse(Errors.unexpected(new SaxonApiException(new XPathException("dynamic error"))));
        assertFalse(Errors.unexpected(new SaxonApiException("compile error")));
    }

    @Test
    void jvmExceptionsAreUnexpected() {
        assertTrue(Errors.unexpected(new ArrayStoreException("arraycopy: element type mismatch")));
        assertTrue(Errors.unexpected(new SaxonApiException(new ArrayStoreException("mismatch"))));
        assertTrue(Errors.unexpected(
                new SaxonApiException(new XPathException(new NullPointerException("boom")))));
        assertTrue(Errors.unexpected(new NoClassDefFoundError("x/Y")));
    }
}
