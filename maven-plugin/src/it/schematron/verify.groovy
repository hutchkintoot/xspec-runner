def s = new groovy.xml.XmlSlurper().parse(new File(basedir, 'target/xspec-reports/junit/TEST-order.xml'))
assert s.@tests == '4' : "tests=${s.@tests}"
assert s.@failures == '0'
assert s.@errors == '0'
assert new File(basedir, 'target/xspec/work/order/order-sch-preprocessed.xsl').isFile()
return true
