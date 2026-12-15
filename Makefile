ANDROID_DIR := android
COMPILER_DIR := tools/blocklist-compiler
ML_DIR := ml
GRADLE := ./gradlew

# Use Homebrew JDK 17 only when JAVA_HOME is unset and the JDK exists.
ifeq ($(origin JAVA_HOME),undefined)
BREW_JDK := $(shell brew --prefix openjdk@17 2>/dev/null)/libexec/openjdk.jdk/Contents/Home
ifneq ($(wildcard $(BREW_JDK)),)
export JAVA_HOME := $(BREW_JDK)
endif
endif

HAS_COMPILER := $(wildcard $(COMPILER_DIR)/go.mod)
HAS_ML := $(wildcard $(ML_DIR)/pyproject.toml)

.DEFAULT_GOAL := help
.PHONY: help test lint build lists clean

help:
	@echo "Targets:"
	@echo "  test   Run Android, Go and Python tests"
	@echo "  lint   Run ktlint, Android lint, go vet, gofmt and ruff"
	@echo "  build  Assemble the play and apk debug builds"
	@echo "  lists  Compile the blocklists into dist/blocklists and release assets into dist/release"
	@echo "  clean  Remove build outputs"

test:
	cd $(ANDROID_DIR) && $(GRADLE) test
ifneq ($(HAS_COMPILER),)
	cd $(COMPILER_DIR) && go test ./...
endif
ifneq ($(HAS_ML),)
	cd $(ML_DIR) && pytest
endif

lint:
	cd $(ANDROID_DIR) && $(GRADLE) ktlintCheck lint
ifneq ($(HAS_COMPILER),)
	cd $(COMPILER_DIR) && go vet ./...
	cd $(COMPILER_DIR) && test -z "$$(gofmt -l .)" || { gofmt -l .; exit 1; }
endif
ifneq ($(HAS_ML),)
	cd $(ML_DIR) && ruff check
endif

build:
	cd $(ANDROID_DIR) && $(GRADLE) assemblePlayDebug assembleApkDebug

lists:
	cd $(COMPILER_DIR) && go run ./cmd/ghbl -config ../../blocklists/lists.yaml -root ../.. -out ../../dist/blocklists -release ../../dist/release

clean:
	cd $(ANDROID_DIR) && $(GRADLE) clean
	rm -rf dist
