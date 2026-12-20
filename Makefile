.PHONY: build smt-check check bench clean
build:
	cd Tai-e && ./gradlew fatJar

smt-check:
	cd Tai-e && ./gradlew smtCheck

check: build
	python3 tests/smoke.py
	python3 tests/relational.py

bench: build
	python3 benchmarks/run.py

clean:
	cd Tai-e && ./gradlew clean
