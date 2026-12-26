@echo off
setlocal
if not exist "%~dp0target\qtlseq.jar" (
    echo Missing target\qtlseq.jar. Build with JDK 11 and mvn package. 1>&2
    exit /b 1
)
set "JAVA=java.exe"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java.exe"
"%JAVA%" -XX:TieredStopAtLevel=1 -jar "%~dp0target\qtlseq.jar" %*
exit /b %ERRORLEVEL%
