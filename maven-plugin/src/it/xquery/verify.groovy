def junit = { name -> new groovy.xml.XmlSlurper().parse(new File(basedir, "target/xspec-reports/junit/TEST-${name}.xml")) }

def calc = junit('calc')
assert calc.@tests == '4' && calc.@failures == '1' && calc.@errors == '0' && calc.@skipped == '1' : calc.attributes()
def failed = calc.'**'.find { it.name() == 'testcase' && it.failure.size() > 0 }
assert failed.@name == 'add is wrong on purpose'
// fn:trace output is kept, like xsl:message output for XSLT
assert calc.'**'.find { it.name() == 'system-out' }.text().contains('calc:double')

// query-at resolved through the catalog
def strings = junit('strings')
assert strings.@tests == '1' && strings.@failures == '0' && strings.@errors == '0' : strings.attributes()

// A syntax error in the module is one error test case holding the compiler's message
def broken = junit('broken')
assert broken.@errors == '1' : broken.attributes()
assert broken.'**'.find { it.name() == 'error' }.text().contains('broken.xqm')

assert new File(basedir, 'target/xspec-reports/html/calc.html').isFile()
assert new File(basedir, 'target/xspec/work/calc/calc-compiled.xq').isFile()
def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 6, Failures: 1, Errors: 1, Skipped: 1')
return true
