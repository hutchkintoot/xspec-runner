<?xml version="1.0" encoding="UTF-8"?>
<!--
  Turns an XSpec report (x:report) into JUnit XML as read by Jenkins, GitLab, Azure DevOps, GitHub Actions
  reporters and the like.

  Unlike XSpec's own junit-report.xsl, every name is qualified by the test id, which is derived from the
  XSpec file's path, so that two files with the same name in different folders stay apart:

    testsuites/@name     = id                        e.g. orders.v2.transform
    testsuite/@name      = id / top-level scenario label
    testcase/@classname  = id
    testcase/@name       = labels of the enclosing scenarios and the test, separated by spaces
    testcase/@file       = path of the XSpec file relative to the test folder, or of the imported XSpec file
                           the expectation is written in
    testcase/@line       = line of the x:expect in that file (when known)
    testsuite/properties/property[@name = 'xspec.root']/@value
                         = absolute path of the folder testcase/@file is relative to, so that editors can find
                           the files

  The stylesheet is compiled with a system id inside the unpacked XSpec distribution (runner/), so the
  include below resolves to XSpec's own helpers.
-->
<xsl:stylesheet version="3.0"
                xmlns:x="http://www.jenitennison.com/xslt/xspec"
                xmlns:xs="http://www.w3.org/2001/XMLSchema"
                xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                xmlns:local="urn:x-xspec-runner:junit"
                exclude-result-prefixes="#all">

    <xsl:include href="../src/common/parse-report.xsl" />

    <xsl:param name="id" as="xs:string" required="yes" />
    <xsl:param name="file" as="xs:string" required="yes" />
    <xsl:param name="time" as="xs:decimal" select="0" />
    <xsl:param name="timestamp" as="xs:string?" select="()" />
    <xsl:param name="hostname" as="xs:string?" select="()" />
    <xsl:param name="system-out" as="xs:string?" select="()" />
    <!-- Line, and file when not the tested XSpec file, of each scenario and expectation, by XSpec's id. -->
    <xsl:param name="lines" as="map(xs:string, xs:integer)" select="map{}" />
    <xsl:param name="files" as="map(xs:string, xs:string)" select="map{}" />
    <xsl:param name="root" as="xs:string?" select="()" />

    <xsl:output method="xml" indent="yes" encoding="UTF-8" />

    <xsl:mode name="local:junit" on-no-match="shallow-skip" />

    <xsl:template match="/" as="element(testsuites)">
        <xsl:apply-templates select="x:report" mode="local:junit" />
    </xsl:template>

    <xsl:template match="x:report" mode="local:junit" as="element(testsuites)">
        <xsl:variable name="tests" as="element(x:test)*" select="descendant::x:test" />
        <testsuites name="{$id}"
                    tests="{count($tests)}"
                    failures="{count($tests[x:is-failed-test(.)])}"
                    errors="0"
                    skipped="{count($tests[x:is-pending-test(.)])}"
                    time="{local:seconds($time)}">
            <xsl:apply-templates select="x:scenario" mode="local:junit" />
            <!-- A report without scenarios still yields one (empty) suite, so the file is never empty. -->
            <xsl:if test="empty(x:scenario)">
                <testsuite name="{$id}" tests="0" failures="0" errors="0" skipped="0" time="0">
                    <xsl:call-template name="local:suite-attributes" />
                    <xsl:call-template name="local:properties" />
                    <xsl:call-template name="local:system-out" />
                </testsuite>
            </xsl:if>
        </testsuites>
    </xsl:template>

    <xsl:template match="x:report/x:scenario" mode="local:junit" as="element(testsuite)">
        <xsl:variable name="tests" as="element(x:test)*" select="descendant::x:test" />
        <testsuite name="{$id} / {local:label(.)}"
                   tests="{count($tests)}"
                   failures="{count($tests[x:is-failed-test(.)])}"
                   errors="0"
                   skipped="{count($tests[x:is-pending-test(.)])}"
                   time="{local:seconds(local:elapsed(.))}">
            <xsl:call-template name="local:suite-attributes" />
            <xsl:call-template name="local:properties" />
            <xsl:apply-templates select="descendant::x:test" mode="local:junit" />
            <xsl:if test="empty(preceding-sibling::x:scenario)">
                <xsl:call-template name="local:system-out" />
            </xsl:if>
        </testsuite>
    </xsl:template>

    <xsl:template match="x:test" mode="local:junit" as="element(testcase)">
        <xsl:variable name="labels" as="xs:string*"
                      select="(ancestor::x:scenario ! local:label(.), local:label(.))[normalize-space()]" />
        <!-- Time of the innermost scenario, shared out over its own tests. -->
        <xsl:variable name="scenario" as="element(x:scenario)" select="parent::x:scenario" />
        <xsl:variable name="elapsed" as="xs:decimal?" select="local:elapsed($scenario)" />
        <testcase name="{string-join($labels, ' ')}"
                  classname="{$id}"
                  file="{($files(string(@id)), $file)[1]}"
                  time="{local:seconds(if (exists($elapsed)) then $elapsed div count($scenario/x:test) else 0)}">
            <xsl:for-each select="$lines(string(@id))">
                <xsl:attribute name="line" select="." />
            </xsl:for-each>
            <xsl:choose>
                <xsl:when test="x:is-pending-test(.)">
                    <skipped message="{(@pending[normalize-space()], 'pending')[1]}" />
                </xsl:when>
                <xsl:when test="x:is-failed-test(.)">
                    <failure message="expect assertion failed" type="xspec.AssertionFailure">
                        <xsl:choose>
                            <xsl:when test="x:is-boolean-test(.)">
                                <xsl:text expand-text="yes">Expecting: {x:test-attr(.)}</xsl:text>
                            </xsl:when>
                            <xsl:when test="x:expect[@select][empty(attribute() except @select)][empty(node())]">
                                <xsl:text expand-text="yes">Expected Result: {x:expect/@select}</xsl:text>
                            </xsl:when>
                            <xsl:otherwise>
                                <xsl:text expand-text="yes">{string-join($labels, ' ')}</xsl:text>
                            </xsl:otherwise>
                        </xsl:choose>
                    </failure>
                </xsl:when>
            </xsl:choose>
        </testcase>
    </xsl:template>

    <xsl:template name="local:suite-attributes" as="attribute()*">
        <xsl:if test="exists($timestamp)">
            <xsl:attribute name="timestamp" select="$timestamp" />
        </xsl:if>
        <xsl:if test="exists($hostname)">
            <xsl:attribute name="hostname" select="$hostname" />
        </xsl:if>
        <xsl:attribute name="file" select="$file" />
    </xsl:template>

    <xsl:template name="local:properties" as="element(properties)?">
        <xsl:if test="exists($root)">
            <properties>
                <property name="xspec.root" value="{$root}" />
            </properties>
        </xsl:if>
    </xsl:template>

    <xsl:template name="local:system-out" as="element(system-out)?">
        <xsl:if test="normalize-space($system-out)">
            <system-out>
                <xsl:value-of select="$system-out" />
            </system-out>
        </xsl:if>
    </xsl:template>

    <xsl:function name="local:label" as="xs:string">
        <xsl:param name="element" as="element()" />
        <xsl:sequence select="normalize-space(string-join($element/x:label, ' '))" />
    </xsl:function>

    <!-- Seconds between the start and end timestamps XSpec writes when measure-time is on. -->
    <xsl:function name="local:elapsed" as="xs:decimal?">
        <xsl:param name="scenario" as="element(x:scenario)" />
        <xsl:variable name="start" select="$scenario/x:timestamp[@event eq 'start']/@at" />
        <xsl:variable name="end" select="$scenario/x:timestamp[@event eq 'end']/@at" />
        <xsl:if test="exists($start) and exists($end)">
            <xsl:sequence select="(xs:dateTime($end[1]) - xs:dateTime($start[1])) div xs:dayTimeDuration('PT1S')" />
        </xsl:if>
    </xsl:function>

    <xsl:function name="local:seconds" as="xs:string">
        <xsl:param name="seconds" as="xs:decimal?" />
        <xsl:sequence select="format-number(($seconds, 0)[1], '0.000')" />
    </xsl:function>

</xsl:stylesheet>
