def dir = new File(basedir, 'target/xspec-reports/junit')
def parse = { new groovy.xml.XmlSlurper().parse(new File(dir, it)) }
// The first file (single thread, files run in path order) fails ...
assert parse('TEST-a-fails.xml').@failures == '1'
// ... so the others are not run, but still reported as skipped.
['b-passes', 'c-passes', 'd-passes'].each {
    def s = parse("TEST-${it}.xml")
    assert s.@skipped == '1' && s.@tests == '1' : "$it: ${s.attributes()}"
    assert s.testsuite.testcase.skipped.@message.toString().contains('fail-fast after a failure in a-fails.xspec')
}
assert !new File(basedir, 'target/xspec/work/b-passes').exists() : 'b-passes must not have run'
def log = new File(basedir, 'build.log').text
assert log.contains('Fail-fast: 3 XSpec files not run after a failure in a-fails.xspec')
assert log.contains('Tests run: 2, Failures: 1, Errors: 0, Skipped: 0, XSpec files not run (fail-fast): 3')
assert log.contains('BUILD FAILURE')
return true
