package io.github.hutchkintoot.xspec.runner;

import net.sf.saxon.Configuration;
import net.sf.saxon.expr.XPathContext;
import net.sf.saxon.lib.ExtensionFunctionCall;
import net.sf.saxon.lib.ExtensionFunctionDefinition;
import net.sf.saxon.lib.Initializer;
import net.sf.saxon.om.Sequence;
import net.sf.saxon.om.StructuredQName;
import net.sf.saxon.value.SequenceType;
import net.sf.saxon.value.StringValue;

/** A test initializer that registers {@code Q{urn:test}greeting()}, like a library's {@code -init:} class. */
public class GreetingInitializer implements Initializer {

    @Override
    public void initialize(Configuration config) {
        config.registerExtensionFunction(new ExtensionFunctionDefinition() {
            @Override
            public StructuredQName getFunctionQName() {
                return new StructuredQName("t", "urn:test", "greeting");
            }

            @Override
            public SequenceType[] getArgumentTypes() {
                return new SequenceType[0];
            }

            @Override
            public SequenceType getResultType(SequenceType[] suppliedArgumentTypes) {
                return SequenceType.SINGLE_STRING;
            }

            @Override
            public ExtensionFunctionCall makeCallExpression() {
                return new ExtensionFunctionCall() {
                    @Override
                    public Sequence call(XPathContext context, Sequence[] arguments) {
                        return new StringValue("hello from an initializer");
                    }
                };
            }
        });
    }
}
