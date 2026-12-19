<?xml version="1.0" encoding="UTF-8"?>
<!--
  Lists where each scenario and expectation of an XSpec file is written, under the id XSpec gives it.

  XSpec numbers scenarios and expectations after resolving x:import and x:like (scenario1-scenario2-expect1),
  so the ids cannot be worked out from one file alone. This stylesheet runs XSpec's own steps for that
  (x:resolve-import and x:combine, imported from the XSLT compiler), after marking each scenario and
  expectation with its line and file while the imports are gathered. The marks survive the later steps, as
  they copy unknown attributes.

  The Schematron expectations (x:expect-assert and the like) are counted as x:expect, as XSpec's Schematron
  preprocessing turns each of them into one x:expect before the ids are made.

  Run with call-template local:map and the XSpec document as the global context item, with line numbering on.
  The stylesheet is compiled with a system id inside the unpacked XSpec distribution (runner/).
-->
<xsl:stylesheet version="3.0"
                xmlns:x="http://www.jenitennison.com/xslt/xspec"
                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:local="urn:x-xspec-runner:source-map"
                exclude-result-prefixes="#all">

    <xsl:import href="../src/compiler/compile-xslt-tests.xsl" />

    <xsl:template name="local:map" as="element(local:map)">
        <xsl:variable name="specs" as="node()*" select="x:resolve-import($initial-document/x:description)" />
        <xsl:variable name="combined" as="document-node()" select="x:combine($specs)" />
        <local:map>
            <xsl:for-each select="$combined//(x:scenario | x:expect)[@local:line]">
                <local:entry id="{@id}" kind="{local-name()}" name="{@local:name}" line="{@local:line}"
                             column="{@local:column}" xspec="{@local:xspec}" />
            </xsl:for-each>
        </local:map>
    </xsl:template>

    <xsl:template match="(x:scenario | x:expect)[not(x:is-user-content(.))]" mode="x:gather-specs"
                  as="element()">
        <xsl:variable name="copy" as="element()">
            <xsl:next-match />
        </xsl:variable>
        <xsl:call-template name="local:mark">
            <xsl:with-param name="copy" select="$copy" />
        </xsl:call-template>
    </xsl:template>

    <xsl:template match="(x:expect-assert | x:expect-not-assert | x:expect-report | x:expect-not-report
                         | x:expect-valid | x:expect-rule)[not(x:is-user-content(.))]"
                  mode="x:gather-specs" as="element(x:expect)">
        <xsl:call-template name="local:mark">
            <xsl:with-param name="copy" as="element(x:expect)">
                <x:expect />
            </xsl:with-param>
        </xsl:call-template>
    </xsl:template>

    <!-- The copy of the context element, with its place in the source added. -->
    <xsl:template name="local:mark" as="element()">
        <xsl:param name="copy" as="element()" required="yes" />
        <xsl:param name="xspec-module-uri" as="xs:anyURI" tunnel="yes" required="yes" />
        <xsl:variable name="line" as="xs:integer" select="x:line-number(.)" />
        <xsl:variable name="column" as="xs:integer" select="x:column-number(.)" />
        <xsl:variable name="name" as="xs:string" select="local-name()" />
        <xsl:for-each select="$copy">
            <xsl:copy>
                <xsl:attribute name="local:line" select="$line" />
                <xsl:attribute name="local:column" select="$column" />
                <xsl:attribute name="local:name" select="$name" />
                <xsl:attribute name="local:xspec" select="$xspec-module-uri" />
                <xsl:sequence select="@* | node()" />
            </xsl:copy>
        </xsl:for-each>
    </xsl:template>

</xsl:stylesheet>
