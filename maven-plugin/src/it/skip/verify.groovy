assert new File(basedir, 'build.log').text.contains('Tests are skipped.')
assert !new File(basedir, 'target/xspec-reports').exists()
return true
