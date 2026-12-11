# Optional qpdf JNI bridge for LitePDF's "Optimize structure" step.
# Built only when Gradle is run with -Plitepdf.qpdf=true. See docs/QPDF.md.
cmake_minimum_required(VERSION 3.22)
project(qpdfjni CXX)

set(CMAKE_CXX_STANDARD 20)

# QPDF_PREBUILT must point at a qpdf install built for this ABI:
#   ${QPDF_PREBUILT}/${ANDROID_ABI}/include/qpdf/*.hh
#   ${QPDF_PREBUILT}/${ANDROID_ABI}/lib/libqpdf.a (plus libjpeg.a)
set(QPDF_PREBUILT "${CMAKE_SOURCE_DIR}/../../../../third_party/qpdf" CACHE PATH "qpdf prebuilt root")
set(QPDF_ABI_DIR "${QPDF_PREBUILT}/${ANDROID_ABI}")

add_library(qpdfjni SHARED qpdf_jni.cpp)
target_include_directories(qpdfjni PRIVATE "${QPDF_ABI_DIR}/include")
target_link_libraries(qpdfjni
    "${QPDF_ABI_DIR}/lib/libqpdf.a"
    "${QPDF_ABI_DIR}/lib/libjpeg.a"
    z log)
