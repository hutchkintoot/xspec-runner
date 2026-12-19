def junit = new File(basedir, 'target/xspec-reports/junit/TEST-add.xml')
assert junit.isFile()
def s = new groovy.xml.XmlSlurper().parse(junit)
assert s.@tests == '2'
assert s.@failures == '1'
def failed = s.testsuite.testcase.find { it.failure.size() > 0 }
assert failed.@name == 'add is the sum'
assert failed.@line == '6'
assert failed.failure.text().contains('Expected Result: 3')
def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 2, Failures: 1, Errors: 0, Skipped: 0')
assert log.contains('There are XSpec test failures')
return true
