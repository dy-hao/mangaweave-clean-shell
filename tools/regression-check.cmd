@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0regression-check.ps1" %*
