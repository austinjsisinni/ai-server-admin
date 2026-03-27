@echo off
set DOCKER_HOST=npipe:////./pipe/dockerDesktopLinuxEngine
cd /d "C:\Users\austi\Desktop\Minecraft Mods\ai-server-admin"
act -W .github/workflows/smoke-test.yml > smoke-run.log 2> smoke-run.log.err
echo EXIT_CODE=%ERRORLEVEL% >> smoke-run.log
