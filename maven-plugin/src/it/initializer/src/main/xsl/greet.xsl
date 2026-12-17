<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:t="urn:test">
  <xsl:template match="greet">
    <greeting>
      <xsl:value-of select="t:greeting()"/>
    </greeting>
  </xsl:template>
</xsl:stylesheet>
