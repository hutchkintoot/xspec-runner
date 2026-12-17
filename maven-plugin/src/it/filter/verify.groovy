def dir = new File(basedir, 'target/xspec-reports/junit')
assert dir.list() as Set == ['TEST-two.hello.xml', 'TEST-query.xml'] as Set : "got ${dir.list()}"
// The filter also picks up the XQuery test, which runs like the others
def q = new groovy.xml.XmlSlurper().parse(new File(dir, 'TEST-query.xml'))
assert q.@tests == '1' && q.@failures == '0' && q.@errors == '0' && q.@skipped == '0' : q.attributes()
return true
