def file = new File(basedir, 'target/xspec-reports/coverage/cobertura.xml')
assert file.isFile()
def parser = new groovy.xml.XmlSlurper(false, false, true)
parser.setFeature('http://apache.org/xml/features/nonvalidating/load-external-dtd', false)
def cov = parser.parse(file)
def classes = cov.packages.package.classes.class
def byFile = classes.collectEntries { [(it.@filename.toString()): it] }
println "Cobertura classes: ${byFile.keySet()}"
// broken.xsl is not well-formed: it is reported with no lines, and the other untested stylesheets still count.
assert byFile.keySet() == ['src/main/xsl/main.xsl', 'src/main/xsl/lib/util.xsl', 'src/main/xsl/untested.xsl',
        'src/main/xsl/lib/also-untested.xsl', 'src/main/xsl/broken.xsl'] as Set

def hits = { cls -> cls.lines.line.collectEntries { [(it.@number.toInteger()): it.@hits.toInteger()] } }
def main = hits(byFile['src/main/xsl/main.xsl'])
println "main.xsl: $main"
assert main[6] > 0 : 'template for a is hit'
assert main[10] == 0 : 'template for b is missed'
def util = hits(byFile['src/main/xsl/lib/util.xsl'])
println "util.xsl: $util"
assert util[4] > 0 : 'util template is hit (by util.xspec)'
def untested = hits(byFile['src/main/xsl/untested.xsl'])
println "untested.xsl: $untested"
assert !untested.isEmpty() && untested.values().every { it == 0 }
def alsoUntested = hits(byFile['src/main/xsl/lib/also-untested.xsl'])
println "also-untested.xsl: $alsoUntested"
assert !alsoUntested.isEmpty() && alsoUntested.values().every { it == 0 }
assert hits(byFile['src/main/xsl/broken.xsl']).isEmpty()

assert cov.@'lines-valid'.toInteger() > 0
assert cov.sources.source.text() == basedir.canonicalPath.replace('\\', '/')
assert new File(basedir, 'target/xspec-reports/html/main-coverage.html').isFile()
def log = new File(basedir, 'build.log').text
assert log.contains('Line coverage: ')
assert log.contains('Could not compute coverage of ') && log.contains('broken.xsl')
// reported once, as a Maven warning: Saxon prints nothing of its own to stderr (issue #42)
assert !log.contains('Error on line')
def index = new File(basedir, 'target/xspec-reports/html/index.html').text
assert index.contains('href="main-coverage.html"') && index.contains('Line coverage')
return true
