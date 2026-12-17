<?xml version="1.0" encoding="UTF-8"?>
<!--
  Reduces an XSpec coverage trace to a status per source line, using XSpec's own rules
  (coverage-report.xsl / coverage-compute-status.xsl) for which nodes count as hit, missed or ignored:

    <lines>
      <module uri="file:/.../stylesheet.xsl">
        <line number="12" status="hit"/>
        <line number="13" status="missed"/>
      </module>
    </lines>

  A line is hit if any element starting on it is hit, missed if none is hit and at least one is missed;
  lines with only ignored elements are left out.

  Parameter stylesheet-uris: when given, these stylesheet modules are reported instead of the ones reached
  from the XSpec file named in the trace. Used with a trace that lists the modules but holds no hits, to
  report stylesheets that no test reached.

  The stylesheet is compiled with a system id inside the unpacked XSpec distribution (runner/).
-->
<xsl:stylesheet version="3.0"
                xmlns:x="http://www.jenitennison.com/xslt/xspec"
                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:local="urn:x-xspec:reporter:coverage-report:local"
                exclude-result-prefixes="#all">

    <xsl:import href="../src/reporter/coverage-report.xsl" />

    <xsl:param name="stylesheet-uris" as="xs:string*" select="()" />

    <xsl:output method="xml" indent="yes" encoding="UTF-8" />

    <!-- Overrides the variable of the same name in coverage-report.xsl. -->
    <xsl:variable name="stylesheet-trees" as="document-node()*"
                  select="if (exists($stylesheet-uris))
                          then $stylesheet-uris ! doc(.)
                          else ($xspec-doc/x:description/resolve-uri(@stylesheet, base-uri()))
                               => doc() => local:collect-stylesheets()" />

    <xsl:template match="document-node(element(trace))" as="element(lines)">
        <lines>
            <xsl:for-each select="$stylesheet-trees/*">
                <xsl:variable name="module-id" as="xs:integer?"
                              select="accumulator-before('module-id-for-node')" />
                <xsl:if test="exists($module-id)">
                    <module uri="{base-uri(.)}">
                        <xsl:variable name="nodes" as="element()*" select="descendant-or-self::*" />
                        <xsl:for-each-group select="$nodes"
                                            group-by="x:line-number(.)">
                            <xsl:sort select="current-grouping-key()" />
                            <xsl:variable name="statuses" as="xs:string*"
                                          select="current-group() ! accumulator-before('computed-status')" />
                            <xsl:choose>
                                <xsl:when test="$statuses = 'hit'">
                                    <line number="{current-grouping-key()}" status="hit" />
                                </xsl:when>
                                <xsl:when test="$statuses = 'missed'">
                                    <line number="{current-grouping-key()}" status="missed" />
                                </xsl:when>
                            </xsl:choose>
                        </xsl:for-each-group>
                    </module>
                </xsl:if>
            </xsl:for-each>
        </lines>
    </xsl:template>

</xsl:stylesheet>
