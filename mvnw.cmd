@echo off
REM EvalRAG Maven launcher.
:: Maven was extracted to %USERPROFILE%\.m2\apache-maven-3.9.9 during project setup.
:: Set JAVA_HOME to the JDK 21 installation.
setlocal
set "JAVA_HOME=C:\Program Files\Java\jdk-21"
set "PATH=%JAVA_HOME%\bin;%PATH%"
set "MVN_HOME=%USERPROFILE%\.m2\apache-maven-3.9.9"
call "%MVN_HOME%\bin\mvn.cmd" %*
