@echo off
rem Runs the XSpec runner with the jars in ..\lib.
rem   JAVA_HOME  the Java to use (17 or later); otherwise java on the PATH
rem   JAVA_OPTS  options for the Java VM, such as -Xmx4g
rem No parenthesised blocks: paths such as "C:\Program Files (x86)" would end them early.
setlocal
set "APP_HOME=%~dp0.."
set "JAVA=java.exe"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java.exe"
if defined JAVA_HOME if not exist "%JAVA%" goto noJava
"%JAVA%" %JAVA_OPTS% -cp "%APP_HOME%\lib\*" io.github.hutchkintoot.xspec.runner.cli.Main %*
exit /b %ERRORLEVEL%

:noJava
echo xspec-runner: JAVA_HOME is "%JAVA_HOME%", but it has no bin\java.exe. 1>&2
exit /b 2
