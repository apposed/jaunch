#!/usr/bin/env bash
echo 'Available targets:
	clean                - remove build files and directories
	compile-launcher     - compile the native launcher (C)
	compile-configurator - compile the Jaunch configurator (Kotlin)
	compile-all          - compile native launcher and Jaunch configurator
	dist                 - generate Jaunch distribution
	demo                 - generate example applications
	test                 - run automated test suite
	test-musl            - run automated test suite on Alpine Linux (needs docker)
'
