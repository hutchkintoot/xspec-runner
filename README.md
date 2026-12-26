# XSpec Runner

[![CI](https://github.com/hutchkintoot/xspec-runner/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/hutchkintoot/xspec-runner/actions/workflows/ci.yml)

Runs [XSpec](https://github.com/xspec/xspec) tests for **XSLT**, **Schematron** and **XQuery**. The same runner
works from Maven, as the `xspec-runner-maven-plugin`, and without Maven, as the `xspec-runner`
[command](#command-line).

What it does differently:

- **Parallel runs.** XSpec files run on a thread pool inside the Maven JVM (`threads`, default one per CPU core).
  Each run gets its own Saxon transformer, coverage listener and message buffer, so runs never share state.
  Each file's log output is printed in one piece when it finishes. The slowest files start first, so a long
  file does not start last and keep the build waiting (see [Run order](#run-order)).
- **Same file names in different folders.** Every test gets an id from its path
  (`orders/v2/transform.xspec` → `orders.v2.transform`). The id names its JUnit file, its suite and its class
  name. Intermediate files and HTML reports are stored in folders that mirror the test tree, so nothing is
  overwritten.
- **CI-standard output.** Test results are written as JUnit XML (`TEST-*.xml`). Coverage is written as
  **Cobertura XML**, which GitLab, the Jenkins Coverage plugin, Codecov, Azure DevOps and others read. JUnit XML
  has no coverage format.

It uses XSpec's own compiler and reporters (the `io.xspec:xspec` distribution from Maven Central) and
Saxon-HE 13. Saxon 12 works too, see [Other XSpec or Saxon versions](#other-xspec-or-saxon-versions). The versions
each release is tested with are listed under [Tested versions](#tested-versions).

## Usage

```xml
<properties>
  <xspec.threads>1C</xspec.threads>
  <xspec.coverage>true</xspec.coverage>
</properties>
```

```xml
<plugin>
  <groupId>io.github.hutchkintoot</groupId>
  <artifactId>xspec-runner-maven-plugin</artifactId>
  <version>0.12.0</version>
  <executions>
    <execution>
      <goals>
        <goal>test</goal>
      </goals>
    </execution>
  </executions>
</plugin>
```

Defaults set as properties, as above, can still be overridden on the command line (`-Dxspec.coverage=false`).
Values set in the plugin's `<configuration>` cannot.

The plugin is on Maven Central from 0.3.0, so no extra repository or login is needed. Version 0.2.0 is
only on GitHub Packages (`https://maven.pkg.github.com/hutchkintoot/xspec-runner-maven-plugin`), which needs a
GitHub token with `read:packages` even to download.

By default the goal is bound to the `test` phase and looks for `src/test/xspec/**/*.xspec`.

```sh
mvn verify                                   # run everything
mvn verify -Dxspec.threads=4                 # four files at a time
mvn verify -Dxspec.test='orders/**'          # only some files (name or glob, comma-separated)
mvn verify -Dxspec.coverage                  # also write coverage
mvn verify -Dxspec.failFast                  # stop at the first failing file
mvn verify -DskipTests                       # skip (also -Dxspec.skip, -Dmaven.test.skip)
mvn xspec-runner:test                        # run the goal on its own
```

## Output

Everything goes under `target/xspec-reports/` (`reportsDirectory`):

| Path | Content |
|---|---|
| `junit/TEST-<id>.xml` | JUnit XML for each XSpec file |
| `html/index.html` | Overview of the run: one row per XSpec file with its status, counts and time, linking to its HTML report and HTML coverage report (`htmlReports`) |
| `html/<path>/<name>.html` | XSpec's HTML report (`htmlReports`) |
| `html/<path>/<name>-coverage.html` | XSpec's HTML coverage report, for the tested stylesheet and the stylesheets in the coverage scope (`coverage` and `htmlReports`) |
| `coverage/cobertura.xml` | Cobertura line coverage for all files (`coverage`) |

Intermediate files (the compiled tests, raw XSpec reports and coverage traces) go to
`target/xspec/work/<path>/<name>/`. XSpec itself is unpacked to `target/xspec/home/`. How long each file took
is kept in `target/xspec/timings.properties` for the [run order](#run-order) of the next build.

### JUnit XML

For `orders/v2/transform.xspec`:

```xml
<testsuites name="orders.v2.transform" tests="3" failures="1" errors="0" skipped="0" time="0.412">
  <testsuite name="orders.v2.transform / totals" tests="3" failures="1" errors="0" skipped="0" time="0.020"
             timestamp="2026-12-05T13:27:11" hostname="build-7" file="orders/v2/transform.xspec">
    <properties>
      <property name="xspec.root" value="/home/me/project/src/test/xspec"/>
    </properties>
    <testcase name="totals with a discount subtracts it" classname="orders.v2.transform"
              file="orders/v2/transform.xspec" line="27" time="0.010">
      <failure message="expect assertion failed" type="xspec.AssertionFailure">Expected Result: 90</failure>
    </testcase>
    …
    <system-out>xsl:message output of the run</system-out>
  </testsuite>
</testsuites>
```

- There is one `testsuite` per top-level scenario. Each `testcase` name is made of the labels of its enclosing
  scenarios followed by the label of its `x:expect`.
- Pending scenarios and expectations are written as `<skipped>`.
- From 0.10.0, `line` is the line of the test case's `x:expect`. For an expectation written in a file that
  `x:import` brings in, `file` names that file. The `xspec.root` property is the folder that `file` is relative
  to, so that editors can find the files (see [Editors](#editors)).
- An XSpec file that cannot be compiled or run (for example, a syntax error in the stylesheet) becomes one
  `testcase` with an `<error>` holding the compiler messages. The remaining files still run.
- XProc XSpec files, and Schematron files with an XQuery query binding, are reported as skipped.
- For XQuery tests, the output of `fn:trace` goes into `system-out`, as `xsl:message` output does for XSLT.
- Scenario times come from XSpec's `measure-time` option. With Saxon-HE the plugin supplies the
  `saxon:timestamp()` function it needs.

### Cobertura XML

- Coverage is measured for XSLT tests only, the same as in XSpec. A line counts as hit, missed or ignored by
  XSpec's own rules (`coverage-report.xsl`), so the numbers match XSpec's HTML coverage report.
- A line's `hits` value is the number of XSpec files that ran it.
- The project folder is the `<source>`. Each `filename` is relative to it (for example `src/main/xsl/main.xsl`),
  which GitLab and Codecov need to place coverage on the right lines. Folders become packages, and stylesheets
  become classes.
- Stylesheets in `coverageSourceDirectories` that no test reaches are reported with 0 % coverage.
- XSpec's per-file HTML coverage reports show the same stylesheets as the Cobertura report: the tested
  stylesheet and the modules it uses that are in the coverage scope (`coverageSourceDirectories`,
  `coverageIncludes` and `coverageExcludes`). Libraries and other stylesheets outside the scope are left out of
  both. XSpec's own report would show every module the tested stylesheet uses.
- XSpec does not measure branches, so every branch count is 0.

## Configuration

| Parameter | Property | Default | |
|---|---|---|---|
| `testSourceDirectory` | `xspec.testSourceDirectory` | `src/test/xspec` | Where to look for XSpec files |
| `includes` / `excludes` | `xspec.includes` / `xspec.excludes` | `**/*.xspec` / none | Globs relative to `testSourceDirectory` |
| `test` | `xspec.test` | | Comma-separated names (`transform`) or globs (`orders/**`) |
| `threads` | `xspec.threads` | `1C` | A number, or a multiple of the CPU cores (`2C`, `0.5C`) |
| `skip` | `xspec.skip` | `false` | Also honours `skipTests` and `maven.test.skip` |
| `failFast` | `xspec.failFast` | `false` | Stop at the first XSpec file that fails or cannot run (see below) |
| `testFailureIgnore` | `xspec.testFailureIgnore` | `${maven.test.failure.ignore}` | Do not fail the build on failures or errors |
| `failIfNoTests` | `xspec.failIfNoTests` | `false` | |
| `reportsDirectory` | `xspec.reportsDirectory` | `target/xspec-reports` | |
| `workDirectory` | `xspec.workDirectory` | `target/xspec` | Unpacked XSpec and intermediate files. Work folders, of other runs too, are not searched for tests |
| `htmlReports` | `xspec.htmlReports` | `true` | XSpec's HTML reports |
| `measureTime` | `xspec.measureTime` | `true` | Time each scenario |
| `coverage` | `xspec.coverage` | `false` | Write Cobertura coverage of XSLT tests |
| `coverageSourceDirectories` | `xspec.coverageSourceDirectories` | `src/main` | Folders of stylesheets whose coverage is reported |
| `coverageIncludes` / `coverageExcludes` | `xspec.coverageIncludes` / `xspec.coverageExcludes` | `**/*.xsl`, `**/*.xslt` / none | Globs relative to those folders |
| `catalogs` | `xspec.catalogs` | | XML catalog files used to resolve URIs |
| `initializers` | `xspec.initializers` | | Saxon initializer classes to run, like `-init:` (see below) |
| `configurationFile` | `xspec.configurationFile` | | A Saxon configuration file to build the processor from |
| `saxonEdition` | `xspec.saxonEdition` | `auto` | `auto`: Saxon-PE/EE when on the plugin's classpath, else HE; `HE`: always HE |
| `licenseFileLocation` | `xspec.licenseFileLocation` | | The Saxon-PE/EE licence file |

Every option can also be given on the command line with its property, which is useful when running the
goal without configuring the plugin in a pom (`mvn io.github.hutchkintoot:xspec-runner-maven-plugin:<version>:test`):

- **List options** (`includes`, `excludes`, `coverageSourceDirectories`, `coverageIncludes`,
  `coverageExcludes`, `catalogs`) take comma-separated values, for example
  `-Dxspec.excludes='slow/**,wip/**'`.
- **Relative paths** are resolved against the project folder.
- **A pom `<configuration>` value wins** over the property: with `<coverage>true</coverage>` in the pom,
  `-Dxspec.coverage=false` has no effect. To set a default that the command line can still override, set
  the property in the pom instead (`<properties><xspec.coverage>true</xspec.coverage></properties>`) and
  leave the parameter out of `<configuration>`.

The build fails after every file has run and every report has been written, so CI always gets complete
reports.

### Run order

XSpec files start slowest first, so that a long file does not start last and keep the build waiting while the
other threads have nothing left to do. A file's time is how long it took in the previous build, kept in
`target/xspec/timings.properties`. Files without a time (new files, or every file after `mvn clean`) start
before the others, in the order they are found. The order changes only when files start; reports are the same.

### Fail fast

With `failFast`, once an XSpec file has a failing test or cannot be compiled or run, files that have not
started yet are not run:

- Each file that is not run still gets a JUnit file holding one skipped test case
  ("Not run: fail-fast after a failure in …"), so CI lists it.
- Files already running on other threads finish and are reported normally. With `threads` greater than 1,
  more than one failure can therefore show up.
- The summary shows how many files were not run, and the build fails as usual.
- Coverage, when enabled, covers only the files that ran.

### Extension functions and Saxon configuration

Libraries that register extension functions with a Saxon initializer (Saxon's `-init:` option) work if you
add the library as a plugin dependency and name the class in `initializers`. For example, DocBook xslTNG:

```xml
<plugin>
  <groupId>io.github.hutchkintoot</groupId>
  <artifactId>xspec-runner-maven-plugin</artifactId>
  <version>…</version>
  <configuration>
    <initializers>
      <initializer>org.docbook.xsltng.extensions.Register</initializer>
    </initializers>
  </configuration>
  <dependencies>
    <dependency>
      <groupId>org.docbook</groupId>
      <artifactId>docbook-xslTNG</artifactId>
      <version>…</version>
    </dependency>
  </dependencies>
</plugin>
```

- Initializers run once, on the processor that all threads share, before any stylesheet is compiled.
- A class that cannot be loaded or that fails stops the build before any test runs.
- For other Saxon settings, point `configurationFile` at a
  [Saxon configuration file](https://www.saxonica.com/documentation13/index.html#!configuration/configuration-file).
  The plugin's own settings (catalogs, initializers, line numbering for coverage) are applied on top of it.

### Tested versions

CI runs all the unit and integration tests of each change, and so of each release. Each release was tested
with these versions; the first XSpec and Saxon-HE version listed is the plugin's default:

| Plugin | XSpec | Saxon-HE | Java |
|---|---|---|---|
| 0.5.0 – 0.12.0 | 4.1.2 | 13.1 and 12.9 | 21 and 17 (Saxon 12.9 on Java 21 only) |
| 0.4.0 | 4.1.2 | 13.1 | 21 and 17 |
| 0.3.0 | 4.1.2 | 13.1 | 21 |

Other versions may work but are not tested. Neither are Saxon-PE and Saxon-EE (see below).

The plugin needs Maven 3.9 or later. From 0.9.0, CI runs the tests on both Maven 3.10 and Maven 3.9. The
[command-line runner](#command-line), also from 0.9.0, is tested with the same XSpec, Saxon and Java versions as
the plugin, and its launchers on Linux and Windows.

Only the latest release gets bug fixes. From 1.0, a new major version starts when a new XSpec or Saxon
version needs a change that breaks the previous one, and the previous major version still gets bug fixes in
patch releases (for example 1.0.1 alongside 2.0.0).

### Other XSpec or Saxon versions

XSpec and Saxon are ordinary plugin dependencies, so you can override them:

```xml
<plugin>
  <groupId>io.github.hutchkintoot</groupId>
  <artifactId>xspec-runner-maven-plugin</artifactId>
  <version>…</version>
  <dependencies>
    <dependency>
      <groupId>io.xspec</groupId>
      <artifactId>xspec</artifactId>
      <version>4.1.2</version>
      <classifier>enduser-files</classifier>
      <type>zip</type>
    </dependency>
  </dependencies>
</plugin>
```

The plugin supports Saxon 13, its default, and Saxon 12. To use Saxon 12, add it the same way:

```xml
    <dependency>
      <groupId>net.sf.saxon</groupId>
      <artifactId>Saxon-HE</artifactId>
      <version>12.9</version>
    </dependency>
```

CI tests the plugin on Saxon-HE 12.9. Coverage uses some of Saxon's internal classes, as XSpec's own coverage
listener does, so it may not work on older 12.x releases or on Saxon versions after 13.

### Saxon-PE and Saxon-EE

To run tests with Saxon-PE or Saxon-EE, add it to the plugin's dependencies from Saxonica's repository:

```xml
<pluginRepositories>
  <pluginRepository>
    <id>saxonica</id>
    <url>https://dev.saxonica.com/maven</url>
  </pluginRepository>
</pluginRepositories>
…
<plugin>
  <groupId>io.github.hutchkintoot</groupId>
  <artifactId>xspec-runner-maven-plugin</artifactId>
  <version>…</version>
  <configuration>
    <licenseFileLocation>${user.home}/saxon/saxon-license.lic</licenseFileLocation>
  </configuration>
  <dependencies>
    <dependency>
      <groupId>com.saxonica</groupId>
      <artifactId>Saxon-PE</artifactId>
      <version>13.1</version>
    </dependency>
  </dependencies>
</plugin>
```

- With the default `saxonEdition` of `auto`, the plugin creates a licensed configuration, which is PE or EE
  when its classes are present. Set `saxonEdition` to `HE` to keep using Saxon-HE.
- The header of the test output names the edition in use, for example `with Saxon-PE 13.1`.
- Without `licenseFileLocation`, Saxon looks for `saxon-license.lic` in its usual places, for example the
  folder named by the `SAXON_HOME` environment variable.
- Use PE or EE 13.x or 12.x, as for HE. Only HE is tested: coverage relies on Saxon internals.

## CI examples

GitLab:

```yaml
test:
  script: mvn -B verify -Dxspec.coverage
  coverage: '/Line coverage: (\d+\.\d+)%/'
  artifacts:
    when: always
    reports:
      junit: target/xspec-reports/junit/TEST-*.xml
      coverage_report:
        coverage_format: cobertura
        path: target/xspec-reports/coverage/cobertura.xml
```

Jenkins (JUnit and Coverage plugins):

```groovy
sh 'mvn -B verify -Dxspec.coverage'
junit 'target/xspec-reports/junit/TEST-*.xml'
recordCoverage tools: [[parser: 'COBERTURA', pattern: 'target/xspec-reports/coverage/cobertura.xml']]
```

GitHub Actions: point any JUnit reporter (for example `mikepenz/action-junit-report`) at
`target/xspec-reports/junit/TEST-*.xml`, and any Cobertura reader (for example Codecov) at
`target/xspec-reports/coverage/cobertura.xml`.

## Command line

From 0.9.0 the runner is also a command, `xspec-runner`, for projects that do not use Maven. It runs the same
code as the plugin, with the same defaults and output. It needs Java 17 or later.

Download `xspec-runner-<version>.zip` from the
[GitHub releases](https://github.com/hutchkintoot/xspec-runner/releases), unzip it and put its `bin`
folder on the `PATH`, or call `bin/xspec-runner` (`bin\xspec-runner.cmd` on Windows) directly. The command is not
on Maven Central.

**With the [Zed extension](https://github.com/hutchkintoot/zed-xspec), on Linux and macOS,** install only the
launcher, a small script that is also in the release (from 0.13.0). It runs the version the extension downloaded,
and so follows its updates:

```sh
mkdir -p ~/.local/bin
rm -f ~/.local/bin/xspec-runner   # an earlier install may be a link, which curl would write through
curl -fsSL -o ~/.local/bin/xspec-runner https://github.com/hutchkintoot/xspec-runner/releases/latest/download/xspec-runner
chmod +x ~/.local/bin/xspec-runner
```

The launcher also finds zips unpacked in `~/.local/share/xspec-runner/`, and runs the highest version it finds.
Set `XSPEC_RUNNER_HOME` to an unpacked folder to run that one instead.

```sh
xspec-runner                              # all tests of the project in the current folder
xspec-runner -j 4                         # four files at a time
xspec-runner -t 'orders/**'               # only some files (name or glob, comma-separated)
xspec-runner --coverage                   # also write coverage
xspec-runner tests                        # search tests/ instead of src/test/xspec
xspec-runner tests/orders.xspec           # run only these files
xspec-runner -C ../project -o reports     # another project folder, reports in ../project/reports
xspec-runner --scenario-at tests/orders.xspec:42   # only the scenario on (or around) line 42
xspec-runner --init                       # write the project file, after asking
xspec-runner --help                       # all options
```

- **Defaults are the plugin's**, in the current folder or the one given with `-C`: tests in `src/test/xspec`,
  [reports](#output) in `target/xspec-reports`, coverage of the stylesheets in `src/main`. Relative paths in
  options are resolved against that folder too.
- **Another test folder:** a project without `src/test/xspec` is searched as a whole, except hidden folders,
  `target`, `node_modules` and the reports and work folders. To name the folder instead, use the
  [project file](#project-file).
- **Paths** after the options are either one folder to search, or XSpec files to run. Named files run even when
  `--include` or `--exclude` would leave them out. Files outside the project's test folder are named, and get
  their [ids](#junit-xml), relative to the project folder.
- **Output** is the plugin's log without Maven's `[INFO]` prefixes, all on standard output so that results stay
  in order when piped. `-q` prints only warnings and failures, `-X` adds debug output. Each failed expectation and
  each located compile error gets a line `path:line:column: failed: …` (or `error: …`), with the path relative to
  the project folder, which editors and terminals link to the place.
- **One scenario:** `--scenario-at FILE:LINE` runs only the scenario that starts on that line of `FILE` (an XSpec
  file or one it imports), or the nearest one that starts before it. The file's other scenarios are reported as
  pending, through XSpec's own `force-focus`. Without paths, it runs `FILE`.

| Exit code | Meaning |
|---|---|
| `0` | All tests passed, or none were found, or `--ignore-failures` was given |
| `1` | Tests failed or could not run, or no tests were found with `--fail-if-no-tests` |
| `2` | Wrong options, or the run could not be set up (for example a broken Saxon configuration file) |

The options match the plugin's [parameters](#configuration):

| Option | Parameter |
|---|---|
| `[PATH...]` | `testSourceDirectory`, or the files to run |
| `-C`, `--basedir` | the project folder |
| `--include`, `--exclude` | `includes`, `excludes` |
| `-t`, `--test` | `test` |
| `-j`, `--threads` | `threads` |
| `--fail-fast` | `failFast` |
| `--ignore-failures` | `testFailureIgnore` |
| `--fail-if-no-tests` | `failIfNoTests` |
| `-o`, `--reports-dir` | `reportsDirectory` |
| `--work-dir` | `workDirectory` |
| `--no-html` | `htmlReports` set to `false` |
| `--no-measure-time` | `measureTime` set to `false` |
| `--coverage` | `coverage` |
| `--coverage-source` | `coverageSourceDirectories` |
| `--coverage-include`, `--coverage-exclude` | `coverageIncludes`, `coverageExcludes` |
| `--catalog` | `catalogs` |
| `--initializer` | `initializers` |
| `--saxon-config` | `configurationFile` |
| `--saxon-edition` | `saxonEdition` |
| `--license` | `licenseFileLocation` |
| `--xspec-home` | the XSpec version, see below |
| `--scenario-at` | none: for editors, see above |

Options that take a list accept it comma-separated (`--exclude 'slow/**,wip/**'`) or repeated.

### Project file

From 0.13.0 the command reads the project's `.xslt/scenarios.json` or `.zed/xslt.json`, the file that
[xslt-tools](https://github.com/hutchkintoot/xslt-tools#running-transformations) and the XSpec language server
use too, so that a run resolves the same catalogs as the editor:

```jsonc
{
  "xspec": { "tests": "xspec" },             // the folder with the XSpec files
  "catalogs": ["catalog.xml"],               // --catalog
  "classpath": ["lib/my-functions.jar"],     // jars and class folders that hold the initializer
  "initializer": "com.example.MyInitializer" // --initializer
}
```

- Everything is optional, and comments are allowed. Paths are relative to the folder that holds `.xslt` or `.zed`.
- The file is searched for in the project folder and then in the folders above it. The nearest one is used, and
  the run prints which. In one folder, `.xslt/scenarios.json` wins.
- An option replaces the file's value: `--catalog` its `catalogs`, `--initializer` its `initializer`, and a folder
  after the options its `tests`.
- Without `--catalog` and `catalogs`, the catalogs in `XML_CATALOG_FILES` are used, separated by `;` or spaces.
- The initializer is the project's own code, and running the tests runs it.

**`xspec-runner --init`** writes the file for you. It looks at the project, shows what it found, and asks before it
writes `.zed/xslt.json`, or adds to the project file that is there. Settings already in the file are not changed.

- If a `pom.xml` in the project runs xspec-runner-maven-plugin, its test folder, catalogs and initializers are used,
  with the jars of the plugin's dependencies from `~/.m2/repository` as the class path. It reads that file only:
  what comes from a parent pom or a profile is left out, and it says so when a value cannot be worked out.
- Otherwise it takes the folder that holds the XSpec files, and the XML catalogs it finds. If there are several
  catalogs, it asks which ones the tests need.
- `--yes` writes without asking, and leaves out what it would have to ask about.

The Maven plugin does not read this file or `XML_CATALOG_FILES`: it is configured in the pom.

### Libraries, Saxon and XSpec versions for the command

The `lib` folder holds the jars the command runs with. Change them to change what the plugin gets from its
`<dependencies>`:

- **Extension functions:** put the library's jar, and the jars it needs, in `lib` and name its initializer, for
  example `--initializer org.docbook.xsltng.extensions.Register` with the DocBook xslTNG jar. Or leave `lib` alone
  and name both in the [project file](#project-file).
- **Saxon 12:** replace `lib/Saxon-HE-13.x.jar` with `Saxon-HE-12.9.jar`.
- **Saxon-PE or Saxon-EE:** replace the Saxon-HE jar with the PE or EE jar and give the licence with `--license`,
  or leave it where Saxon looks by itself. As in the plugin, only HE is tested.
- **Another XSpec:** XSpec 4.1.2 is built into the command. To use another version, unpack XSpec's
  `enduser-files` zip and point `--xspec-home` at the folder.

`JAVA_HOME` chooses the Java to run with, and `JAVA_OPTS` passes options to it, for example
`JAVA_OPTS=-Xmx4g`.

## Editors

The XSpec language server, [xspec-tools](https://github.com/hutchkintoot/xspec-tools), checks XSpec files with
this project's core and shows the failures of the last run on their `x:expect`, read from the JUnit reports.
The [XSpec extension for Zed](https://github.com/hutchkintoot/zed-xspec) uses it, and runs tests with the
`xspec-runner` command.

Up to 0.11.0, xspec-tools was built here, and its jar and an `xspec-runner` launcher for it were attached to
this project's releases. From 0.12.0 it is released from its own repository.

## Not supported

- XProc XSpec tests, and Schematron with an XQuery binding (XQS). Both are reported as skipped.
- Coverage for Schematron and XQuery. XSpec measures coverage only for XSLT.

## Building

```sh
./mvnw verify  # unit tests and the integration tests in maven-plugin/src/it (maven-invoker-plugin)
```

The build has these modules under a parent pom (`xspec-runner-parent`):

| Module | Artifact | Content |
|---|---|---|
| `core/` | `xspec-runner-core` | The runner itself, with no dependency on Maven: test discovery, the parallel run, the JUnit, HTML and Cobertura reports, and the unit tests |
| `maven-plugin/` | `xspec-runner-maven-plugin` | The `test` goal, which passes its parameters to the core, and the integration tests |
| `cli/` | `xspec-runner-cli` | The [command](#command-line) and its zip |

The [language server](#editors) uses `xspec-runner-core` from Maven Central to check single files. The core
types it relies on are listed in the core's `package-info.java`: keep them compatible between minor releases,
and note any change in the release notes.

## Releasing

1. In a pull request, set the version in every pom
   (`./mvnw versions:set -DnewVersion=0.3.0 -DgenerateBackupPoms=false`) and in the usage example in this README
   to the release (for example `0.3.0`) and merge it.
2. Tag the merge and push the tag: `git tag -a v0.3.0 -m "Release 0.3.0" && git push origin v0.3.0`.
   The Deploy workflow builds, signs and uploads the release to the Central Portal, which publishes it once
   it passes validation. It shows up on Maven Central within about half an hour, and can never be changed or
   removed afterwards. Uploads are listed on [central.sonatype.com](https://central.sonatype.com/publishing/deployments).
   It then attaches the command-line zip (`xspec-runner-<version>.zip`), its `.sha256` and the launcher
   (`cli/src/launcher/xspec-runner`) to the GitHub release of the tag. If there is no release yet, it creates a draft release with them: write the notes there
   and publish it.
3. In another pull request, move the poms to the next `-SNAPSHOT` version the same way.

To check the release build locally without uploading anything, run it on a non-SNAPSHOT version (signing
uses your gpg agent):

```sh
./mvnw deploy -P release -DskipUpload
```

## Licence

MIT, see [LICENSE](LICENSE). `CoverageTraceListener` is ported from XSpec's `XSLTCoverageTraceListener` (MIT, © Jeni Tennison and the
XSpec contributors).
