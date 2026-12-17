<?xml version="1.0" encoding="UTF-8"?>
<sch:schema xmlns:sch="http://purl.oclc.org/dsdl/schematron" queryBinding="xslt3">
  <sch:pattern>
    <sch:rule context="order">
      <sch:assert id="has-id" test="@id">An order needs an id.</sch:assert>
      <sch:report id="big" test="count(line) gt 2">A big order.</sch:report>
    </sch:rule>
  </sch:pattern>
</sch:schema>
