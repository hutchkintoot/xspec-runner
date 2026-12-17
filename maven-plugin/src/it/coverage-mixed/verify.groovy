// An XSLT test and a Schematron test in one run with coverage on: both run, and only the XSLT
// test is traced, so the Schematron and the XSLT made from it stay out of the coverage report.
def junit = { name -> new groovy.xml.XmlSlurper().parse(new File(basedir, "target/xspec-reports/junit/TEST-${name}.xml")) }
def main = junit('main')
assert main.@tests == '1' && main.@failures == '0' && main.@errors == '0' : "main: tests=${main.@tests} failures=${main.@failures} errors=${main.@errors}"
def order = junit('order')
assert order.@tests == '4' && order.@failures == '0' && order.@errors == '0' : "order: tests=${order.@tests} failures=${order.@failures} errors=${order.@errors}"

def parser = new groovy.xml.XmlSlurper(false, false, true)
parser.setFeature('http://apache.org/xml/features/nonvalidating/load-external-dtd', false)
def cov = parser.parse(new File(basedir, 'target/xspec-reports/coverage/cobertura.xml'))
def byFile = cov.packages.package.classes.class.collectEntries { [(it.@filename.toString()): it] }
println "Cobertura classes: ${byFile.keySet()}"
assert byFile.keySet() == ['src/main/xsl/main.xsl'] as Set
def hits = byFile['src/main/xsl/main.xsl'].lines.line.collectEntries { [(it.@number.toInteger()): it.@hits.toInteger()] }
println "main.xsl: $hits"
assert hits[4] > 0 : 'template for a is hit'
assert hits[8] == 0 : 'template for b is missed'

def work = new File(basedir, 'target/xspec/work')
assert new File(work, 'order/order-sch-preprocessed.xsl').isFile()
assert new File(work, 'main/main-coverage.xml').isFile()
assert !new File(work, 'order/order-coverage.xml').exists()

def html = new File(basedir, 'target/xspec-reports/html')
assert new File(html, 'main-coverage.html').isFile()
assert !new File(html, 'order-coverage.html').exists()
def index = new File(html, 'index.html').text
assert index.contains('href="main-coverage.html"') && !index.contains('order-coverage.html')
assert new File(basedir, 'build.log').text.contains('Line coverage: ')
return true
