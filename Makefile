.PHONY: build smt-check check bench bench-control clean
build:
	cd Tai-e && ./gradlew fatJar

smt-check: build
	python3 tests/smoke.py

check: smt-check
	python3 tests/relational.py

bench: build
	python3 benchmarks/run.py

bench-control: build
	python3 benchmarks/control/check_witnesses.py
	bash benchmarks/control/run.sh 1 3

clean:
	cd Tai-e && ./gradlew clean
