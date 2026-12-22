// Filament's binaries for Linux are built against glibc 2.38, but all they need from it are these
// functions. The new ones differ from the old only in accepting binary literals, or in not setting
// errno. With them defined here, the library also loads on older systems.

#include <cstdarg>

extern "C" {

// The names are given explicitly because the headers would turn them into the new ones.
long old_strtol(char const*, char**, int) __asm__("strtol");
long long old_strtoll(char const*, char**, int) __asm__("strtoll");
unsigned long old_strtoul(char const*, char**, int) __asm__("strtoul");
unsigned long long old_strtoull(char const*, char**, int) __asm__("strtoull");
int old_vsscanf(char const*, char const*, va_list) __asm__("vsscanf");

long __isoc23_strtol(char const* text, char** end, int base) { return old_strtol(text, end, base); }
long long __isoc23_strtoll(char const* text, char** end, int base) { return old_strtoll(text, end, base); }
unsigned long __isoc23_strtoul(char const* text, char** end, int base) { return old_strtoul(text, end, base); }
unsigned long long __isoc23_strtoull(char const* text, char** end, int base) { return old_strtoull(text, end, base); }

// The ones that take a locale, for libc++. It is a pointer in every glibc.
long old_strtol_l(char const*, char**, int, void*) __asm__("strtol_l");
long long old_strtoll_l(char const*, char**, int, void*) __asm__("strtoll_l");
unsigned long old_strtoul_l(char const*, char**, int, void*) __asm__("strtoul_l");
unsigned long long old_strtoull_l(char const*, char**, int, void*) __asm__("strtoull_l");

long __isoc23_strtol_l(char const* text, char** end, int base, void* locale) { return old_strtol_l(text, end, base, locale); }
long long __isoc23_strtoll_l(char const* text, char** end, int base, void* locale) { return old_strtoll_l(text, end, base, locale); }
unsigned long __isoc23_strtoul_l(char const* text, char** end, int base, void* locale) { return old_strtoul_l(text, end, base, locale); }
unsigned long long __isoc23_strtoull_l(char const* text, char** end, int base, void* locale) { return old_strtoull_l(text, end, base, locale); }

int __isoc23_vsscanf(char const* text, char const* format, va_list arguments) { return old_vsscanf(text, format, arguments); }

int __isoc23_sscanf(char const* text, char const* format, ...) {
    va_list arguments;
    va_start(arguments, format);
    int const count = old_vsscanf(text, format, arguments);
    va_end(arguments);
    return count;
}

// The first version of each, which every glibc still has.
#ifdef __aarch64__
#define FIRST_GLIBC "GLIBC_2.17"
#else
#define FIRST_GLIBC "GLIBC_2.2.5"
#endif
__asm__(".symver old_fmod, fmod@" FIRST_GLIBC);
__asm__(".symver old_fmodf, fmodf@" FIRST_GLIBC);
double old_fmod(double, double);
float old_fmodf(float, float);

// Calls to fmod() and fmodf() come here, through the linker's --wrap.
double __wrap_fmod(double x, double y) { return old_fmod(x, y); }
float __wrap_fmodf(float x, float y) { return old_fmodf(x, y); }

}
