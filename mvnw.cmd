@REM ----------------------------------------------------------------------------
@REM Maven Wrapper startup batch script (Windows)
@REM ----------------------------------------------------------------------------
@echo off
setlocal

set MAVEN_PROJECTBASEDIR=%~dp0
set WRAPPER_JAR="%MAVEN_PROJECTBASEDIR%\.mvn\wrapper\maven-wrapper.jar"
set WRAPPER_URL="https://repo.maven.apache.org/maven2/org/apache/maven/wrapper/maven-wrapper/3.2.0/maven-wrapper-3.2.0.jar"
set MAVEN_DIST_URL="https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.6/apache-maven-3.9.6-bin.zip"

@REM Try to find JAVA_HOME
if not defined JAVA_HOME (
  for /f "tokens=*" %%i in ('where java 2^>nul') do (
    for %%j in ("%%~dpi..") do set "JAVA_HOME=%%~fj"
    goto foundJava
  )
)
:foundJava

if not defined JAVA_HOME (
  echo ERROR: JAVA_HOME not set and 'java' not found in PATH.
  exit /b 1
)

set "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
if not exist "%JAVA_EXE%" set "JAVA_EXE=java"

@REM Download wrapper jar if missing
if not exist %WRAPPER_JAR% (
  echo Downloading Maven Wrapper...
  powershell -Command "Invoke-WebRequest -Uri %WRAPPER_URL% -OutFile %WRAPPER_JAR%"
)

"%JAVA_EXE%" ^
  -jar %WRAPPER_JAR% ^
  -Dmaven.multiModuleProjectDirectory="%MAVEN_PROJECTBASEDIR%" ^
  %*
