<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="3.0"
    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:xs="http://www.w3.org/2001/XMLSchema"
    xmlns:my="urn:my"
    exclude-result-prefixes="#all">

  <xsl:template match="name">
    <greeting>Hello, <xsl:value-of select="."/>!</greeting>
  </xsl:template>

  <xsl:function name="my:shout" as="xs:string">
    <xsl:param name="s" as="xs:string"/>
    <xsl:sequence select="upper-case($s) || '!'"/>
  </xsl:function>
</xsl:stylesheet>
