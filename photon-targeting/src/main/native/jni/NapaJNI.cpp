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

#include <algorithm>
#include <cstdint>

#include "napa_core.h"
#include "org_photonvision_jni_NapaJni.h"

extern "C" {

/*
 * Class:     org_photonvision_jni_NapaJni
 * Method:    create
 * Signature: (Ljava/lang/String;)J
 */
JNIEXPORT jlong JNICALL
Java_org_photonvision_jni_NapaJni_create
  (JNIEnv* env, jclass, jstring family)
{
  if (!family) {
    return 0;
  }
  const char* fam = env->GetStringUTFChars(family, nullptr);
  if (!fam) {
    return 0;
  }
  napa_detector* det = napa_create_family(fam);
  env->ReleaseStringUTFChars(family, fam);
  return reinterpret_cast<jlong>(det);
}

/*
 * Class:     org_photonvision_jni_NapaJni
 * Method:    destroy
 * Signature: (J)V
 */
JNIEXPORT void JNICALL
Java_org_photonvision_jni_NapaJni_destroy
  (JNIEnv*, jclass, jlong ptr)
{
  if (!ptr) {
    return;
  }
  napa_destroy(reinterpret_cast<napa_detector*>(ptr));
}

/*
 * Class:     org_photonvision_jni_NapaJni
 * Method:    detect
 * Signature: (JJIIIIIIIII[I[I[F[DI)I
 */
JNIEXPORT jint JNICALL
Java_org_photonvision_jni_NapaJni_detect
  (JNIEnv* env, jclass, jlong detector, jlong imageAddr, jint width,
   jint height, jint stride, jint minTagPx, jint maxHamming, jint minContrast,
   jint minBorderCells, jint sharpeningX100, jint splitTouching, jint options,
   jintArray ids, jintArray hammings,
   jfloatArray decisionMargins, jdoubleArray corners, jint maxOut)
{
  if (!detector || !imageAddr || maxOut <= 0) {
    return -1;
  }

  napa_params params;
  params.min_tag_px = minTagPx;
  params.max_hamming = maxHamming;
  params.min_contrast = minContrast;
  params.min_border_cells = minBorderCells;
  params.sharpening_x100 = sharpeningX100;
  params.split_touching = splitTouching;

  const int cap = std::min(maxOut, 64);
  napa_detection out[64];
  auto* det = reinterpret_cast<napa_detector*>(detector);
  const auto* img = reinterpret_cast<const uint8_t*>(imageAddr);
  // napa_detect_options is tag36h11-only (it returns -1 for other families), so
  // the plain call stays the default path.
  int n = options == 0
              ? napa_detect(det, img, width, height, stride, &params, out, cap)
              : napa_detect_options(det, img, width, height, stride, &params,
                                    out, cap, 0, 0,
                                    static_cast<unsigned>(options));
  if (n <= 0) {
    return n;
  }

  jint* idBuf = env->GetIntArrayElements(ids, nullptr);
  jint* hamBuf = env->GetIntArrayElements(hammings, nullptr);
  jfloat* marginBuf = env->GetFloatArrayElements(decisionMargins, nullptr);
  jdouble* cornerBuf = env->GetDoubleArrayElements(corners, nullptr);
  if (!idBuf || !hamBuf || !marginBuf || !cornerBuf) {
    if (idBuf) {
      env->ReleaseIntArrayElements(ids, idBuf, JNI_ABORT);
    }
    if (hamBuf) {
      env->ReleaseIntArrayElements(hammings, hamBuf, JNI_ABORT);
    }
    if (marginBuf) {
      env->ReleaseFloatArrayElements(decisionMargins, marginBuf, JNI_ABORT);
    }
    if (cornerBuf) {
      env->ReleaseDoubleArrayElements(corners, cornerBuf, JNI_ABORT);
    }
    return -1;
  }

  const int idLen = env->GetArrayLength(ids);
  const int hamLen = env->GetArrayLength(hammings);
  const int marginLen = env->GetArrayLength(decisionMargins);
  const int cornerLen = env->GetArrayLength(corners);
  const int written = std::min(n, std::min(idLen, std::min(hamLen, marginLen)));
  for (int i = 0; i < written; ++i) {
    idBuf[i] = out[i].id;
    hamBuf[i] = out[i].hamming;
    marginBuf[i] = out[i].decision_margin;
    if ((i + 1) * 8 <= cornerLen) {
      for (int k = 0; k < 8; ++k) {
        cornerBuf[i * 8 + k] = out[i].corners[k];
      }
    }
  }

  env->ReleaseIntArrayElements(ids, idBuf, 0);
  env->ReleaseIntArrayElements(hammings, hamBuf, 0);
  env->ReleaseFloatArrayElements(decisionMargins, marginBuf, 0);
  env->ReleaseDoubleArrayElements(corners, cornerBuf, 0);
  return written;
}

}  // extern "C"
