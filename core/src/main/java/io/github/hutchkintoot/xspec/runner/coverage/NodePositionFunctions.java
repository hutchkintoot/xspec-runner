package io.github.hutchkintoot.xspec.runner.coverage;

import java.util.function.ToIntFunction;

import net.sf.saxon.expr.XPathContext;
import net.sf.saxon.lib.ExtensionFunctionCall;
import net.sf.saxon.lib.ExtensionFunctionDefinition;
import net.sf.saxon.om.NodeInfo;
import net.sf.saxon.om.Sequence;
import net.sf.saxon.om.StructuredQName;
import net.sf.saxon.value.Int64Value;
import net.sf.saxon.value.SequenceType;

/**
 * {@code x:line-number($node)} and {@code x:column-number($node)}, which XSpec's coverage report needs.
 * Saxon PE/EE provide {@code saxon:line-number} instead; with Saxon-HE XSpec ships these as Java extension
 * functions, re-implemented here so they can be registered on the plugin's Saxon configuration.
 */
public final class NodePositionFunctions {

    private static final String XSPEC_NS = "http://www.jenitennison.com/xslt/xspec";

    private NodePositionFunctions() {
    }

    public static ExtensionFunctionDefinition lineNumber() {
        return new Definition("line-number", NodeInfo::getLineNumber);
    }

    public static ExtensionFunctionDefinition columnNumber() {
        return new Definition("column-number", NodeInfo::getColumnNumber);
    }

    private static final class Definition extends ExtensionFunctionDefinition {
        private final StructuredQName name;
        private final ToIntFunction<NodeInfo> position;

        Definition(String localName, ToIntFunction<NodeInfo> position) {
            this.name = new StructuredQName("x", XSPEC_NS, localName);
            this.position = position;
        }

        @Override
        public StructuredQName getFunctionQName() {
            return name;
        }

        @Override
        public SequenceType[] getArgumentTypes() {
            return new SequenceType[] {SequenceType.SINGLE_NODE};
        }

        @Override
        public SequenceType getResultType(SequenceType[] suppliedArgumentTypes) {
            return SequenceType.SINGLE_INTEGER;
        }

        @Override
        public ExtensionFunctionCall makeCallExpression() {
            return new ExtensionFunctionCall() {
                @Override
                public Sequence call(XPathContext context, Sequence[] arguments) throws net.sf.saxon.trans.XPathException {
                    NodeInfo node = (NodeInfo) arguments[0].head();
                    return Int64Value.makeIntegerValue(position.applyAsInt(node));
                }
            };
        }
    }
}
