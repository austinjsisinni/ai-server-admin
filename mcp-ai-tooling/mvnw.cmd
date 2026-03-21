@REM ----------------------------------------------------------------------------
@REM Maven Wrapper startup batch script
@REM Generated for Apache Maven 3.9.9
@REM ----------------------------------------------------------------------------
@echo off

SET MAVEN_WRAPPER_JAR="%MAVEN_PROJECTBASEDIR%\.mvn\wrapper\maven-wrapper.jar"
SET MAVEN_WRAPPER_PROPERTIES="%MAVEN_PROJECTBASEDIR%\.mvn\wrapper\maven-wrapper.properties"

@REM --- Find JAVA_HOME ---
IF DEFINED JAVA_HOME (
    SET "JAVA_EXE=%JAVA_HOME%\bin\java.exe"
) ELSE (
    SET "JAVA_EXE=java"
)

@REM --- Bootstrap the wrapper jar if needed ---
IF NOT EXIST %MAVEN_WRAPPER_JAR% (
    "%JAVA_EXE%" -classpath "%CLASSPATH%" org.apache.maven.wrapper.MavenWrapperMain %*
    EXIT /B %ERRORLEVEL%
)

"%JAVA_EXE%" -classpath %MAVEN_WRAPPER_JAR% org.apache.maven.wrapper.MavenWrapperMain %*
EXIT /B %ERRORLEVEL%
