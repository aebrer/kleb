# kleb (issue 16): the undo runtime's JNI over the vendored llama.cpp.
# Resolves the llama.cpp API via dlopen/dlsym at runtime — no link-time
# dependency on the prebuilt libraries, so the build never breaks on ABI
# packaging; non-arm64 ABIs fail gracefully at runtime instead.
LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)

LOCAL_MODULE := kleb_undo
LOCAL_SRC_FILES := kleb_undo_runtime.cpp
LOCAL_C_INCLUDES := \
    $(LOCAL_PATH)/../../../../third_party/llama.cpp/include \
    $(LOCAL_PATH)/../../../../third_party/llama.cpp/ggml/include
LOCAL_CFLAGS += -Wall -Wextra
LOCAL_LDFLAGS += -ldl

include $(BUILD_SHARED_LIBRARY)