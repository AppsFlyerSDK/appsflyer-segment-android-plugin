SHELL := /usr/bin/env bash
.SHELLFLAGS := -euo pipefail -c
.DEFAULT_GOAL := help

GRADLE := ./gradlew
ANDROID_SDK ?= $(or $(ANDROID_HOME),$(ANDROID_SDK_ROOT),$(HOME)/Library/Android/sdk)
ADB ?= $(if $(shell command -v adb 2>/dev/null),adb,$(ANDROID_SDK)/platform-tools/adb)
EMULATOR ?= $(if $(shell command -v emulator 2>/dev/null),emulator,$(ANDROID_SDK)/emulator/emulator)
AVD ?=
SAMPLE_APP_ID := com.appsflyer.segment.app

.PHONY: help build test lint emulator sample sample-install sample-run e2e check publish-local publish clean

help: ## Show this help menu
	@grep -E '^[a-zA-Z0-9_-]+:.*?## .*$$' $(MAKEFILE_LIST) | sort | awk 'BEGIN {FS = ":.*?## "}; {printf "\033[36m%-16s\033[0m %s\n", $$1, $$2}'

build: ## Build the :app release AAR library
	$(GRADLE) :app:assembleRelease

test: ## Run unit tests across all modules (matches CI)
	$(GRADLE) test

lint: ## Run Android Lint checks
	$(GRADLE) lint

emulator: ## Boot an Android emulator if no device is connected (override AVD to pick one)
	@if "$(ADB)" devices | awk 'NR>1 && $$2=="device" {found=1} END {exit !found}'; then \
		exit 0; \
	fi; \
	if ! "$(ADB)" devices | awk 'NR>1 && $$2=="offline" {found=1} END {exit !found}'; then \
		AVD_NAME="$(AVD)"; \
		if [ -z "$$AVD_NAME" ]; then \
			AVD_NAME="$$("$(EMULATOR)" -list-avds | sed -n '1p')"; \
		fi; \
		if [ -z "$$AVD_NAME" ]; then \
			echo "No Android AVD found. Create one in Android Studio Device Manager." >&2; \
			exit 1; \
		fi; \
		echo "Starting emulator '$$AVD_NAME'..."; \
		nohup "$(EMULATOR)" -avd "$$AVD_NAME" </dev/null >/dev/null 2>&1 & \
	fi; \
	"$(ADB)" wait-for-device; \
	for _ in $$(seq 1 60); do \
		if [ "$$("$(ADB)" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" = "1" ]; then \
			exit 0; \
		fi; \
		sleep 2; \
	done; \
	echo "Timed out waiting for Android device to finish booting." >&2; \
	exit 1

sample: ## Build the :segmenttestapp debug APK
	$(GRADLE) :segmenttestapp:assembleDebug

sample-install: emulator ## Boot emulator if needed and install :segmenttestapp debug APK
	$(GRADLE) :segmenttestapp:installDebug

sample-run: sample-install ## Install and launch :segmenttestapp on a connected device or emulator
	"$(ADB)" shell am start -n $(SAMPLE_APP_ID)/.MainActivity

e2e: emulator ## Build :segmenttestapp and run local Android E2E (.af-e2e/test-plan.json). Needs an emulator/device + jq.
	@command -v jq >/dev/null || { echo "jq is required (brew install jq)"; exit 1; }
	PATH="$$(dirname "$(ADB)"):$$PATH" ./scripts/af-scenario-runner.sh --platform android --plan .af-e2e/test-plan.json --build

check: test lint build sample ## Run tests, lint, library build, and sample build

publish-local: ## Publish the :app release AAR to local Maven (~/.m2)
	$(GRADLE) :app:publishToMavenLocal

publish: ## Publish the :app release AAR to AWS CodeArtifact (requires AWS SSO and env vars)
	bash .github/bash_scripts/publish.sh

clean: ## Clean Gradle build artifacts and E2E reports
	$(GRADLE) clean
	rm -rf .af-e2e/reports/*
