# Minimal replacement for the AndroidNdkModules CMake module removed from NDK r27.
# Provides android_ndk_import_module_cpufeatures() used by Tesseract4Android.
macro(android_ndk_import_module_cpufeatures)
  if(NOT TARGET cpufeatures)
    add_library(cpufeatures STATIC
      ${ANDROID_NDK}/sources/android/cpufeatures/cpu-features.c)
    target_include_directories(cpufeatures PUBLIC
      ${ANDROID_NDK}/sources/android/cpufeatures)
  endif()
endmacro()
