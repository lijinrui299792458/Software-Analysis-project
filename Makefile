.PHONY: build smt-check check clean
build:
	cd Tai-e && ./gradlew fatJar

smt-check:
	cd Tai-e && ./gradlew smtCheck

check: build
	python3 tests/smoke.py
	python3 tests/relational.py

clean:
	cd Tai-e && ./gradlew clean
