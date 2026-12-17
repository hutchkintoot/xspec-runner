def s = new groovy.xml.XmlSlurper().parse(new File(basedir, 'target/xspec-reports/junit/TEST-greet.xml'))
assert s.@tests == '1' && s.@failures == '0' && s.@errors == '0' : s.attributes()
return true
