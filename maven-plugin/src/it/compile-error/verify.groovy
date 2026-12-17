def dir = new File(basedir, 'target/xspec-reports/junit')
def broken = new groovy.xml.XmlSlurper().parse(new File(dir, 'TEST-broken.xml'))
assert broken.@errors == '1'
assert broken.testsuite.testcase.error.size() == 1
// one broken file does not stop the others
def ok = new groovy.xml.XmlSlurper().parse(new File(dir, 'TEST-ok.xml'))
assert ok.@tests == '1' && ok.@failures == '0' && ok.@errors == '0'
def log = new File(basedir, 'build.log').text
assert log.contains('Tests run: 2, Failures: 0, Errors: 1, Skipped: 0')
def index = new File(basedir, 'target/xspec-reports/html/index.html').text
assert index.contains('href="ok.html"') && !index.contains('href="broken.html"')
assert index.contains('<tr class="error">')
return true
