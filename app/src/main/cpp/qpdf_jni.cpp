// JNI bridge: linearize + object streams with qpdf.
#include <jni.h>
#include <string>
#include <qpdf/QPDF.hh>
#include <qpdf/QPDFWriter.hh>

extern "C" JNIEXPORT jstring JNICALL
Java_app_litepdf_compress_Qpdf_nativeOptimize(JNIEnv* env, jclass, jstring jin, jstring jout) {
    const char* in = env->GetStringUTFChars(jin, nullptr);
    const char* out = env->GetStringUTFChars(jout, nullptr);
    std::string error;
    try {
        QPDF pdf;
        pdf.processFile(in);
        QPDFWriter w(pdf, out);
        w.setLinearization(true);
        w.setObjectStreamMode(qpdf_o_generate);
        w.setCompressStreams(true);
        w.setStreamDataMode(qpdf_s_compress);
        w.write();
    } catch (std::exception& e) {
        error = e.what();
        if (error.empty()) error = "qpdf failed";
    }
    env->ReleaseStringUTFChars(jin, in);
    env->ReleaseStringUTFChars(jout, out);
    return env->NewStringUTF(error.c_str());
}
