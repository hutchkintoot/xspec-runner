package io.github.hutchkintoot.xspec.runner;

import java.time.Instant;

import net.sf.saxon.expr.XPathContext;
import net.sf.saxon.lib.ExtensionFunctionCall;
import net.sf.saxon.lib.ExtensionFunctionDefinition;
import net.sf.saxon.om.Sequence;
import net.sf.saxon.om.StructuredQName;
import net.sf.saxon.value.DateTimeValue;
import net.sf.saxon.value.SequenceType;

/**
 * {@code saxon:timestamp()}: the current date and time, re-evaluated at every call (unlike
 * {@code current-dateTime()}, which is fixed for a whole transformation).
 * <p>
 * XSpec uses it to time scenarios when {@code measure-time} is on. Saxon PE/EE have it built in; for Saxon-HE
 * the plugin registers this one.
 */
final class TimestampFunction extends ExtensionFunctionDefinition {

    static final String SAXON_NS = "http://saxon.sf.net/";

    @Override
    public StructuredQName getFunctionQName() {
        return new StructuredQName("saxon", SAXON_NS, "timestamp");
    }

    @Override
    public SequenceType[] getArgumentTypes() {
        return new SequenceType[0];
    }

    @Override
    public SequenceType getResultType(SequenceType[] suppliedArgumentTypes) {
        return SequenceType.SINGLE_ATOMIC;
    }

    @Override
    public boolean hasSideEffects() {
        // Stops Saxon from evaluating the call once and reusing the value.
        return true;
    }

    @Override
    public boolean dependsOnFocus() {
        return false;
    }

    @Override
    public ExtensionFunctionCall makeCallExpression() {
        return new ExtensionFunctionCall() {
            @Override
            public Sequence call(XPathContext context, Sequence[] arguments) {
                return DateTimeValue.fromJavaInstant(Instant.now());
            }
        };
    }
}
