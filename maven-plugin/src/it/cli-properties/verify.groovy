def junit = new File(basedir, 'target/xspec-reports/junit')
// includes: .xspec plus *.test.xml; excludes: drop/**
assert junit.list() as Set == ['TEST-keep.main.xml', 'TEST-keep.util.xml', 'TEST-keep.main_test.xml'] as Set : "got ${junit.list()}"

def parser = new groovy.xml.XmlSlurper(false, false, true)
parser.setFeature('http://apache.org/xml/features/nonvalidating/load-external-dtd', false)
def cov = parser.parse(new File(basedir, 'target/xspec-reports/coverage/cobertura.xml'))
def files = cov.packages.package.classes.class.collect { it.@filename.toString() } as Set
// coverageExcludes drops untested.xsl; the nested source folder lib/ is reported once
assert files == ['src/main/xsl/main.xsl', 'src/main/xsl/lib/util.xsl'] as Set : "got $files"
return true
