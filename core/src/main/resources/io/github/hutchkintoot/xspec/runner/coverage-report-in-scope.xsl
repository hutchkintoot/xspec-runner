<?xml version="1.0" encoding="UTF-8"?>
<!--
  XSpec's HTML coverage report (coverage-report.xsl) for the stylesheets in the coverage scope only.

  XSpec's report shows every stylesheet module reachable from the tested stylesheet, so for a stylesheet built on
  a large library (such as DocBook) every test file's report renders the whole library again. This one shows the
  tested stylesheet and the reachable modules whose URIs are in $scope-uris, the same stylesheets the Cobertura
  report covers. Coverage of the modules shown is computed exactly as in XSpec's report.

  Parameter scope-uris: the URIs of the stylesheets in the coverage scope, in file:/ or file:/// form.

  The stylesheet is compiled with a system id inside the unpacked XSpec distribution (runner/).
-->
<xsl:stylesheet version="3.0"
                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:local="urn:x-xspec:reporter:coverage-report:local"
                xmlns:scope="urn:x-xspec-runner:coverage-scope"
                exclude-result-prefixes="#all">

    <xsl:import href="../src/reporter/coverage-report.xsl" />

    <xsl:param name="scope-uris" as="xs:string*" select="()" />

    <xsl:variable name="scope:uris" as="xs:string*" select="$scope-uris ! scope:comparable(.)" />

    <!-- Overrides the variable of the same name in coverage-report.xsl. -->
    <xsl:variable name="stylesheet-trees" as="document-node()+"
                  select="($stylesheet-uri => doc() => local:collect-stylesheets())
                          [base-uri(.) eq $stylesheet-uri or scope:comparable(base-uri(.)) = $scope:uris]" />

    <!-- Saxon gives file system URIs as file:/x/y, java.nio as file:///x/y: compare in one form. -->
    <xsl:function name="scope:comparable" as="xs:string">
        <xsl:param name="uri" as="xs:anyAtomicType" />
        <xsl:sequence select="replace(string($uri), '^file:///', 'file:/')" />
    </xsl:function>

</xsl:stylesheet>
