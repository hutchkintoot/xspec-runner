def junitDir = new File(basedir, 'target/xspec-reports/junit')
def a = new File(junitDir, 'TEST-a.format.xml')
def b = new File(junitDir, 'TEST-b.format.xml')
assert a.isFile() && b.isFile() : "expected one JUnit file per path, got ${junitDir.list()}"
def slurp = { new groovy.xml.XmlSlurper().parse(it) }
def sa = slurp(a), sb = slurp(b)
assert sa.@name == 'a.format' && sb.@name == 'b.format'
assert sa.testsuite.@name == 'a.format / format'
assert sb.testsuite.@name == 'b.format / format'
assert sa.testsuite.testcase.@classname == 'a.format'
assert sb.testsuite.testcase.@classname == 'b.format'
assert sa.testsuite.testcase.@file == 'a/format.xspec'
assert sa.@failures == '0' && sb.@failures == '0'
// work files and HTML reports are kept apart too
assert new File(basedir, 'target/xspec/work/a/format/format-compiled.xsl').isFile()
assert new File(basedir, 'target/xspec/work/b/format/format-compiled.xsl').isFile()
assert new File(basedir, 'target/xspec-reports/html/a/format.html').isFile()
assert new File(basedir, 'target/xspec-reports/html/b/format.html').isFile()
def index = new File(basedir, 'target/xspec-reports/html/index.html').text
assert index.contains('href="a/format.html"') && index.contains('href="b/format.html"')
return true
