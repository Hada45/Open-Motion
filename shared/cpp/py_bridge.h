#pragma once

typedef char* (*am_python_answer)(const char* request);

int am_python_start(const char* library, const char* home, const char* program, const char* bytecode, am_python_answer respond, char* problem, int size);
int am_python_run(const char* code);
