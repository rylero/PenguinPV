/*
 * Copyright (C) Photon Vision.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

#ifndef _WIN32
#include <dlfcn.h>
#endif
#include <mutex>
#include <string>

#include <opencv2/core/mat.hpp>
#include <opencv2/imgcodecs.hpp>
#include <opencv2/imgproc.hpp>
#include <wpi/util/RawFrame.hpp>
#include <wpi/util/jni_util.hpp>

#include "org_photonvision_jni_CscoreExtras.h"
#include "wpi/cs/cscore_raw.hpp"

// from wpilib, licensed under the wpilib BSD license
using namespace wpi::util::java;
static JException videoEx;
static const JExceptionInit exceptions[] = {
    {"edu/wpi/first/cscore/VideoException", &videoEx}};
static void ReportError(JNIEnv* env, CS_Status status) {
  if (status == CS_OK) {
    return;
  }
  std::string_view msg;
  std::string msgBuf;
  switch (status) {
    case CS_PROPERTY_WRITE_FAILED:
      msg = "property write failed";
      break;
    case CS_INVALID_HANDLE:
      msg = "invalid handle";
      break;
    case CS_WRONG_HANDLE_SUBTYPE:
      msg = "wrong handle subtype";
      break;
    case CS_INVALID_PROPERTY:
      msg = "invalid property";
      break;
    case CS_WRONG_PROPERTY_TYPE:
      msg = "wrong property type";
      break;
    case CS_READ_FAILED:
      msg = "read failed";
      break;
    case CS_SOURCE_IS_DISCONNECTED:
      msg = "source is disconnected";
      break;
    case CS_EMPTY_VALUE:
      msg = "empty value";
      break;
    case CS_BAD_URL:
      msg = "bad URL";
      break;
    case CS_TELEMETRY_NOT_ENABLED:
      msg = "telemetry not enabled";
      break;
    default: {
      msgBuf = std::format("unknown error code={}", status);
      msg = msgBuf;
      break;
    }
  }
  videoEx.Throw(env, msg);
}
static inline bool CheckStatus(JNIEnv* env, CS_Status status) {
  if (status != CS_OK) {
    ReportError(env, status);
  }
  return status == CS_OK;
}

static inline int GetCVFormat(int wpiFormat) {
  auto format = static_cast<WPI_PixelFormat>(wpiFormat);

  switch (format) {
    case WPI_PIXFMT_YUYV:
    case WPI_PIXFMT_RGB565:
    case WPI_PIXFMT_Y16:
    case WPI_PIXFMT_UYVY:
      return CV_8UC2;
    case WPI_PIXFMT_BGR:
      return CV_8UC3;
    case WPI_PIXFMT_BGRA:
      return CV_8UC4;
    case WPI_PIXFMT_GRAY:
    case WPI_PIXFMT_MJPEG:
    case WPI_PIXFMT_UNKNOWN:
    default:
      return CV_8UC1;
  }
}

#include <cstdio>

namespace {
// Match libjpeg-turbo TJPF_GRAY / TJFLAG_FASTDCT|FASTUPSAMPLE without a compile-time dep.
constexpr int kTjpfGray = 6;
constexpr int kTjFastFlags = 2048 | 256;

struct TjApi {
    void* lib = nullptr;
    void* (*init)() = nullptr;
    int (*destroy)(void*) = nullptr;
    int (*header)(void*, unsigned char*, unsigned long, int*, int*, int*) = nullptr;
    int (*decomp)(void*, unsigned char*, unsigned long, unsigned char*, int, int, int, int,
                  int) = nullptr;
};

TjApi& turboJpegApi() {
    static TjApi api;
    static std::once_flag once;
    std::call_once(once, [] {
#ifndef _WIN32
        // turbojpeg is only looked up on Linux; elsewhere decodeFrame uses cv::imdecode.
        const char* paths[] = {"/opt/photon-napa/lib/libturbojpeg.so.0", "libturbojpeg.so.0",
                               "libturbojpeg.so", nullptr};
        for (int i = 0; paths[i]; ++i) {
            api.lib = dlopen(paths[i], RTLD_LAZY);
            if (api.lib) {
                break;
            }
        }
        if (!api.lib) {
            return;
        }
        api.init = reinterpret_cast<void* (*)()>(dlsym(api.lib, "tjInitDecompress"));
        api.destroy = reinterpret_cast<int (*)(void*)>(dlsym(api.lib, "tjDestroy"));
        api.header = reinterpret_cast<int (*)(void*, unsigned char*, unsigned long, int*, int*, int*)>(
                dlsym(api.lib, "tjDecompressHeader2"));
        api.decomp = reinterpret_cast<int (*)(void*, unsigned char*, unsigned long, unsigned char*,
                                              int, int, int, int, int)>(
                dlsym(api.lib, "tjDecompress2"));
        if (!api.init || !api.destroy || !api.header || !api.decomp) {
            api.lib = nullptr;
        } else {
            std::fprintf(stderr, "[CscoreExtras] turbojpeg gray decode enabled\n");
        }
#endif
    });
    return api;
}

bool turboJpegGray(const unsigned char* p, unsigned long n, cv::Mat* out) {
    auto& api = turboJpegApi();
    if (!api.lib || !p || n < 2 || !out) {
        return false;
    }
    thread_local void* handle = nullptr;
    if (!handle) {
        handle = api.init();
    }
    if (!handle) {
        return false;
    }
    int w = 0;
    int h = 0;
    int sub = 0;
    if (api.header(handle, const_cast<unsigned char*>(p), n, &w, &h, &sub) != 0 || w <= 0 ||
        h <= 0) {
        return false;
    }
    out->create(h, w, CV_8UC1);
    return api.decomp(handle, const_cast<unsigned char*>(p), n, out->data, w, 0, h, kTjpfGray,
                      kTjFastFlags) == 0;
}
}  // namespace

extern "C" {

/*
 * Class:     org_photonvision_jni_CscoreExtras
 * Method:    grabRawSinkFrameTimeoutLastTime
 * Signature: (IJDJ)J
 */
JNIEXPORT jlong JNICALL
Java_org_photonvision_jni_CscoreExtras_grabRawSinkFrameTimeoutLastTime
  (JNIEnv* env, jclass, jint sink, jlong framePtr, jdouble timeout,
   jlong lastFrameTimeout)
{
  auto* frame = reinterpret_cast<wpi::util::RawFrame*>(framePtr);
  CS_Status status = 0;

  // fill frame with a copy of the latest frame from the Source
  auto rv = wpi::cs::GrabSinkFrameTimeoutLastTime(
      static_cast<CS_Sink>(sink), *frame, timeout, lastFrameTimeout, &status);
  if (!CheckStatus(env, status)) {
    return 0;
  }

  return rv;
}

/*
 * Class:     org_photonvision_jni_CscoreExtras
 * Method:    wrapRawFrame
 * Signature: (J)J
 */
JNIEXPORT jlong JNICALL
Java_org_photonvision_jni_CscoreExtras_wrapRawFrame
  (JNIEnv*, jclass, jlong framePtr)
{
  auto* frame = reinterpret_cast<wpi::util::RawFrame*>(framePtr);

  return reinterpret_cast<jlong>(new cv::Mat(frame->height, frame->width,
                                             GetCVFormat(frame->pixelFormat),
                                             frame->data, frame->stride));
}

/*
 * Class:     org_photonvision_jni_CscoreExtras
 * Method:    decodeFrame
 * Signature: (JZ)J
 */
JNIEXPORT jlong JNICALL
Java_org_photonvision_jni_CscoreExtras_decodeFrame
  (JNIEnv*, jclass, jlong framePtr, jboolean grayscale)
{
  auto* frame = reinterpret_cast<wpi::util::RawFrame*>(framePtr);
  if (!frame || !frame->data || frame->width <= 0 || frame->height <= 0) {
    return 0;
  }

  auto* out = new cv::Mat();
  const auto* p = frame->data;
  size_t nbytes = frame->size;
  if (nbytes == 0) {
    int rowBytes = frame->stride > 0 ? frame->stride : frame->width;
    nbytes = static_cast<size_t>(rowBytes) * static_cast<size_t>(frame->height);
  }

  const bool looksJpeg = nbytes >= 2 && p[0] == 0xFF && p[1] == 0xD8;
  if (looksJpeg || frame->pixelFormat == WPI_PIXFMT_MJPEG) {
    if (grayscale && turboJpegGray(p, static_cast<unsigned long>(nbytes), out) &&
        !out->empty()) {
      return reinterpret_cast<jlong>(out);
    }
    cv::Mat buf(1, static_cast<int>(nbytes), CV_8UC1, frame->data);
    cv::imdecode(buf, grayscale ? cv::IMREAD_GRAYSCALE : cv::IMREAD_COLOR, out);
    if (!out->empty()) {
      return reinterpret_cast<jlong>(out);
    }
    const size_t bgrBytes =
        static_cast<size_t>(frame->width) * static_cast<size_t>(frame->height) * 3;
    if (nbytes < bgrBytes) {
      delete out;
      return 0;
    }
  }

  const size_t step = frame->stride > 0
                          ? static_cast<size_t>(frame->stride)
                          : static_cast<size_t>(cv::Mat::AUTO_STEP);

  if (frame->pixelFormat == WPI_PIXFMT_GRAY) {
    cv::Mat gray(frame->height, frame->width, CV_8UC1, frame->data, step);
    if (grayscale) {
      gray.copyTo(*out);
    } else {
      cv::cvtColor(gray, *out, cv::COLOR_GRAY2BGR);
    }
    return reinterpret_cast<jlong>(out);
  }

  cv::Mat bgr(frame->height, frame->width, CV_8UC3, frame->data, step);
  if (grayscale) {
    cv::cvtColor(bgr, *out, cv::COLOR_BGR2GRAY);
  } else {
    bgr.copyTo(*out);
  }
  return reinterpret_cast<jlong>(out);
}

/*
 * Class:     org_photonvision_jni_CscoreExtras
 * Method:    getTimestampSourceNative
 * Signature: (J)I
 */
JNIEXPORT jint JNICALL
Java_org_photonvision_jni_CscoreExtras_getTimestampSourceNative
  (JNIEnv*, jclass, jlong framePtr)
{
  auto* frame = reinterpret_cast<wpi::util::RawFrame*>(framePtr);
  return frame->timestampSrc;
}

}  // extern "C"
