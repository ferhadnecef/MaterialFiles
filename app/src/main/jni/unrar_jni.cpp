#include <jni.h>
#include <unistd.h>
#include <cerrno>
#include <cstdint>
#include <cstring>
#include <string>

#define _UNIX
#include "unrar/dll.hpp"

namespace {

struct ExtractContext {
    int fd;
    const char* password;
    bool writeFailed;
};

int CALLBACK unrarCallback(UINT msg, LPARAM userData, LPARAM p1, LPARAM p2) {
    auto* ctx = reinterpret_cast<ExtractContext*>(userData);
    switch (msg) {
        case UCM_LARGEDICT:
            // Allow any dictionary size (128MB, 256MB, 512MB, 1GB+)
            return 1;
        case UCM_PROCESSDATA: {
            if (!ctx || ctx->fd < 0) return 1;
            const auto* buf = reinterpret_cast<const uint8_t*>(p1);
            int remaining = static_cast<int>(p2);
            while (remaining > 0) {
                ssize_t written = write(ctx->fd, buf, static_cast<size_t>(remaining));
                if (written < 0) {
                    if (errno == EINTR) continue;
                    ctx->writeFailed = true;
                    return -1;
                }
                buf += written;
                remaining -= static_cast<int>(written);
            }
            return 1;
        }
        case UCM_NEEDPASSWORD: {
            if (ctx && ctx->password && ctx->password[0] != '\0' && p1 != 0 && p2 > 0) {
                char* dst = reinterpret_cast<char*>(p1);
                size_t maxLen = static_cast<size_t>(p2);
                strncpy(dst, ctx->password, maxLen - 1);
                dst[maxLen - 1] = '\0';
                return 1;
            }
            return -1;
        }
        default:
            return 1;
    }
}

int64_t filetimeToUnixSeconds(uint32_t low, uint32_t high) {
    uint64_t ft = (static_cast<uint64_t>(high) << 32) | static_cast<uint64_t>(low);
    const uint64_t epochDiff = 116444736000000000ULL;
    if (ft <= epochDiff) return 0;
    return static_cast<int64_t>((ft - epochDiff) / 10000000ULL);
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL
Java_me_zhanghai_android_files_provider_archive_archiver_UnrarNative_nativeListEntries(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jArchivePath,
    jstring jPassword,
    jobject outNames,
    jobject outSizes,
    jobject outIsDirs,
    jobject outMtimeSeconds
) {
    const char* arcPath = env->GetStringUTFChars(jArchivePath, nullptr);
    const char* pwd = jPassword ? env->GetStringUTFChars(jPassword, nullptr) : nullptr;

    ExtractContext ctx{-1, pwd, false};
    RAROpenArchiveDataEx openData{};
    openData.ArcName = const_cast<char*>(arcPath);
    openData.OpenMode = RAR_OM_LIST;
    openData.Callback = unrarCallback;
    openData.UserData = reinterpret_cast<LPARAM>(&ctx);

    HANDLE handle = RAROpenArchiveEx(&openData);
    if (!handle || openData.OpenResult != ERAR_SUCCESS) {
        int res = openData.OpenResult ? static_cast<int>(openData.OpenResult) : ERAR_EOPEN;
        if (pwd) env->ReleaseStringUTFChars(jPassword, pwd);
        env->ReleaseStringUTFChars(jArchivePath, arcPath);
        return res;
    }
    if (pwd && pwd[0] != '\0') {
        RARSetPassword(handle, const_cast<char*>(pwd));
    }

    jclass listCls = env->FindClass("java/util/List");
    jmethodID listAdd = env->GetMethodID(listCls, "add", "(Ljava/lang/Object;)Z");
    jclass longCls = env->FindClass("java/lang/Long");
    jmethodID longValueOf = env->GetStaticMethodID(longCls, "valueOf", "(J)Ljava/lang/Long;");
    jclass boolCls = env->FindClass("java/lang/Boolean");
    jmethodID boolValueOf = env->GetStaticMethodID(boolCls, "valueOf", "(Z)Ljava/lang/Boolean;");

    RARHeaderDataEx header{};
    int status = ERAR_SUCCESS;
    while ((status = RARReadHeaderEx(handle, &header)) == ERAR_SUCCESS) {
        std::string name(header.FileName);
        for (char& ch : name) {
            if (ch == '\\') ch = '/';
        }
        bool isDir = (header.Flags & RHDF_DIRECTORY) != 0;
        uint64_t size = (static_cast<uint64_t>(header.UnpSizeHigh) << 32) |
                        static_cast<uint64_t>(header.UnpSize);
        int64_t mtime = filetimeToUnixSeconds(header.MtimeLow, header.MtimeHigh);

        jstring jName = env->NewStringUTF(name.c_str());
        jobject jSize = env->CallStaticObjectMethod(longCls, longValueOf, static_cast<jlong>(size));
        jobject jDir = env->CallStaticObjectMethod(boolCls, boolValueOf, static_cast<jboolean>(isDir));
        jobject jMtime = env->CallStaticObjectMethod(longCls, longValueOf, static_cast<jlong>(mtime));

        env->CallBooleanMethod(outNames, listAdd, jName);
        env->CallBooleanMethod(outSizes, listAdd, jSize);
        env->CallBooleanMethod(outIsDirs, listAdd, jDir);
        env->CallBooleanMethod(outMtimeSeconds, listAdd, jMtime);

        env->DeleteLocalRef(jName);
        env->DeleteLocalRef(jSize);
        env->DeleteLocalRef(jDir);
        env->DeleteLocalRef(jMtime);

        int proc = RARProcessFileW(handle, RAR_SKIP, nullptr, nullptr);
        if (proc != ERAR_SUCCESS) {
            status = proc;
            break;
        }
    }

    RARCloseArchive(handle);
    if (pwd) env->ReleaseStringUTFChars(jPassword, pwd);
    env->ReleaseStringUTFChars(jArchivePath, arcPath);

    return (status == ERAR_END_ARCHIVE || status == ERAR_SUCCESS) ? ERAR_SUCCESS : status;
}

extern "C" JNIEXPORT jint JNICALL
Java_me_zhanghai_android_files_provider_archive_archiver_UnrarNative_nativeExtractEntryToFd(
    JNIEnv* env,
    jobject /* thiz */,
    jstring jArchivePath,
    jstring jPassword,
    jstring jTargetName,
    jint writeFd
) {
    const char* arcPath = env->GetStringUTFChars(jArchivePath, nullptr);
    const char* pwd = jPassword ? env->GetStringUTFChars(jPassword, nullptr) : nullptr;
    const char* targetName = env->GetStringUTFChars(jTargetName, nullptr);

    ExtractContext ctx{static_cast<int>(writeFd), pwd, false};
    RAROpenArchiveDataEx openData{};
    openData.ArcName = const_cast<char*>(arcPath);
    openData.OpenMode = RAR_OM_EXTRACT;
    openData.Callback = unrarCallback;
    openData.UserData = reinterpret_cast<LPARAM>(&ctx);

    HANDLE handle = RAROpenArchiveEx(&openData);
    if (!handle || openData.OpenResult != ERAR_SUCCESS) {
        int res = openData.OpenResult ? static_cast<int>(openData.OpenResult) : ERAR_EOPEN;
        env->ReleaseStringUTFChars(jTargetName, targetName);
        if (pwd) env->ReleaseStringUTFChars(jPassword, pwd);
        env->ReleaseStringUTFChars(jArchivePath, arcPath);
        return res;
    }
    if (pwd && pwd[0] != '\0') {
        RARSetPassword(handle, const_cast<char*>(pwd));
    }

    RARHeaderDataEx header{};
    int status = ERAR_SUCCESS;
    bool found = false;
    while ((status = RARReadHeaderEx(handle, &header)) == ERAR_SUCCESS) {
        std::string name(header.FileName);
        for (char& ch : name) {
            if (ch == '\\') ch = '/';
        }
        if (name == targetName) {
            found = true;
            status = RARProcessFileW(handle, RAR_EXTRACT, nullptr, nullptr);
            break;
        }
        int skipRes = RARProcessFileW(handle, RAR_SKIP, nullptr, nullptr);
        if (skipRes != ERAR_SUCCESS) {
            status = skipRes;
            break;
        }
    }

    RARCloseArchive(handle);
    env->ReleaseStringUTFChars(jTargetName, targetName);
    if (pwd) env->ReleaseStringUTFChars(jPassword, pwd);
    env->ReleaseStringUTFChars(jArchivePath, arcPath);

    if (!found) return ERAR_END_ARCHIVE;
    if (ctx.writeFailed) return ERAR_EWRITE;
    return status;
}
