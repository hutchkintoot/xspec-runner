<?xml version="1.0" encoding="UTF-8"?>
<xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
  <!-- Outside the coverage source folder -->
  <xsl:import href="../../../vendor/library.xsl"/>
  <!-- In the folder, but left out by coverageExcludes -->
  <xsl:import href="vendored/excluded.xsl"/>
  <xsl:include href="lib/in-scope.xsl"/>

  <xsl:template match="a">
    <from-main/>
  </xsl:template>
</xsl:stylesheet>
