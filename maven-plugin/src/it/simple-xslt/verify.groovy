def junit = new File(basedir, 'target/xspec-reports/junit/TEST-hello.xml')
assert junit.isFile() : "missing $junit"
def suites = new groovy.xml.XmlSlurper().parse(junit)
assert suites.@name == 'hello'
assert suites.@tests == '3'
assert suites.@failures == '0'
assert suites.@skipped == '1'
assert suites.testsuite.size() == 2
assert suites.testsuite.testcase.every { it.@classname == 'hello' }
assert new File(basedir, 'target/xspec-reports/html/hello.html').isFile()
def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 3, Failures: 0, Errors: 0, Skipped: 1')
return true
