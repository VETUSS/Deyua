// [deyva-local] GCC 8.1 has no char8_t: make std::u8string the narrow string so
// engine/src/core/file_path.hpp compiles against this old toolchain.
#pragma once
#include <string>
namespace std {
using u8string = basic_string<char>;
}
