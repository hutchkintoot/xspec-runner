// The per-file HTML coverage report shows the same stylesheets as the Cobertura report: the tested stylesheet
// and the modules in the coverage scope, not those outside the source folder or left out by coverageExcludes.
def html = new File(basedir, 'target/xspec-reports/html/main-coverage.html').text
def modules = (html =~ /<h2 class="(\w+)">module: ([^<]*)/).collect { [it[2].trim(), it[1]] }
println "Modules in main-coverage.html: $modules"
def shown = modules.collect { it[0] }
assert shown.size() == 2
assert shown.any { it.endsWith('/src/main/xsl/main.xsl') }
assert shown.any { it.endsWith('/src/main/xsl/lib/in-scope.xsl') }
assert modules.every { it[1] == 'successful' } : 'both modules are used'

def parser = new groovy.xml.XmlSlurper(false, false, true)
parser.setFeature('http://apache.org/xml/features/nonvalidating/load-external-dtd', false)
def cov = parser.parse(new File(basedir, 'target/xspec-reports/coverage/cobertura.xml'))
def files = cov.packages.package.classes.class.collect { it.@filename.toString() } as Set
println "Cobertura classes: $files"
assert files == ['src/main/xsl/main.xsl', 'src/main/xsl/lib/in-scope.xsl'] as Set
return true
