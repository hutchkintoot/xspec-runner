def dir = new File(basedir, 'target/xspec-reports/junit')
def files = dir.listFiles().findAll { it.name.startsWith('TEST-') }
assert files.size() == 13 : "got ${files*.name}"
files.each {
    def s = new groovy.xml.XmlSlurper().parse(it)
    assert s.@tests == '2' && s.@failures == '0' && s.@errors == '0' : "${it.name}: ${s.attributes()}"
}
assert new File(dir, 'TEST-group0.fib1.xml').isFile()
assert new File(dir, 'TEST-group1.fib1.xml').isFile()
def log = new File(basedir, 'build.log').text
assert log.contains('Running 13 XSpec files on 4 threads')
assert log.contains('Tests run: 26, Failures: 0, Errors: 0, Skipped: 0')
// each file's result is logged as one line, never interleaved with another's
assert (log =~ /Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: [0-9.]+ s - in group[0-2]\/fib[0-9]+\.xspec/).count == 13
return true
