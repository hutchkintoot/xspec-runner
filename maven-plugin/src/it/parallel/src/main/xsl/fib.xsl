<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:f="urn:f">
  <!-- Deliberately slow, so that runs overlap. -->
  <xsl:function name="f:fib" as="xs:integer">
    <xsl:param name="n" as="xs:integer"/>
    <xsl:sequence select="if ($n lt 2) then $n else f:fib($n - 1) + f:fib($n - 2)"/>
  </xsl:function>
  <xsl:template match="n">
    <xsl:message select="'fib of ' || ."/>
    <fib><xsl:value-of select="f:fib(xs:integer(.))"/></fib>
  </xsl:template>
</xsl:stylesheet>
