// SPDX-License-Identifier: MIT
// Copyright (c) 2026 johnmeissner (rf-atak-plugin)
//
// JNI for me.radiomesh.rfdl.codec.Codec2 (core-java), shared by the ATAK and TAKX plugins: a handle per encoder/decoder, 8 kHz 16-bit mono frames in and out.
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <codec2/codec2.h>

#define FN(name) Java_me_radiomesh_rfdl_codec_Codec2_##name

JNIEXPORT jlong JNICALL FN(nativeCreate)(JNIEnv *env, jclass cls, jint mode)
{
	(void)env;
	(void)cls;
	return (jlong)(intptr_t)codec2_create(mode);
}

JNIEXPORT void JNICALL FN(nativeDestroy)(JNIEnv *env, jclass cls, jlong h)
{
	(void)env;
	(void)cls;
	if (h)
	{
		codec2_destroy((struct CODEC2 *)(intptr_t)h);
	}
}

JNIEXPORT jint JNICALL FN(nativeSamplesPerFrame)(JNIEnv *env, jclass cls, jlong h)
{
	(void)env;
	(void)cls;
	return codec2_samples_per_frame((struct CODEC2 *)(intptr_t)h);
}

JNIEXPORT jint JNICALL FN(nativeBytesPerFrame)(JNIEnv *env, jclass cls, jlong h)
{
	(void)env;
	(void)cls;
	return codec2_bytes_per_frame((struct CODEC2 *)(intptr_t)h);
}

// One frame: pcm (samples per frame) -> bits (bytes per frame)
JNIEXPORT void JNICALL FN(nativeEncode)(JNIEnv *env, jclass cls, jlong h, jshortArray pcm, jbyteArray bits)
{
	(void)cls;
	jshort *in = (*env)->GetShortArrayElements(env, pcm, NULL);
	jbyte *out = (*env)->GetByteArrayElements(env, bits, NULL);
	codec2_encode((struct CODEC2 *)(intptr_t)h, (unsigned char *)out, (short *)in);
	(*env)->ReleaseByteArrayElements(env, bits, out, 0);
	(*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
}

// One frame: bits -> pcm
JNIEXPORT void JNICALL FN(nativeDecode)(JNIEnv *env, jclass cls, jlong h, jbyteArray bits, jshortArray pcm)
{
	(void)cls;
	jbyte *in = (*env)->GetByteArrayElements(env, bits, NULL);
	jshort *out = (*env)->GetShortArrayElements(env, pcm, NULL);
	codec2_decode((struct CODEC2 *)(intptr_t)h, (short *)out, (const unsigned char *)in);
	(*env)->ReleaseShortArrayElements(env, pcm, out, 0);
	(*env)->ReleaseByteArrayElements(env, bits, in, JNI_ABORT);
}
