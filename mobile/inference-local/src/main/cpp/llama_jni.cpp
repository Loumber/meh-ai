#include <jni.h>
#include "llama.h"

#include <algorithm>
#include <atomic>
#include <memory>
#include <stdexcept>
#include <string>
#include <thread>
#include <vector>

namespace {
using Cancellation = std::atomic_bool;

constexpr int context_tokens = 4096;
constexpr int batch_tokens = 256;
constexpr int output_tokens = 384;

// Restrict generation to a complete JSON object. Agent Core validates the ReAct fields.
constexpr const char * json_grammar = R"GBNF(
root ::= object
object ::= "{" ws (string ws ":" ws value (ws "," ws string ws ":" ws value)*)? ws "}"
array ::= "[" ws (value (ws "," ws value)*)? ws "]"
value ::= object | array | string | number | "true" | "false" | "null"
string ::= "\"" ([^"\\\x00-\x1F] | "\\" (["\\/bfnrt] | "u" [0-9a-fA-F]{4}))* "\""
number ::= "-"? ("0" | [1-9] [0-9]*) ("." [0-9]+)? ([eE] [-+]? [0-9]+)?
ws ::= [ \t\r\n]{0,8}
)GBNF";

void fail(JNIEnv * env, const char * message) {
    if (!env->ExceptionCheck()) {
        jclass type = env->FindClass("com/meh/ai/inference/local/LocalInferenceException");
        if (type != nullptr) env->ThrowNew(type, message);
    }
}

std::string bytes(JNIEnv * env, jbyteArray input) {
    std::string result(env->GetArrayLength(input), '\0');
    env->GetByteArrayRegion(input, 0, static_cast<jsize>(result.size()),
                            reinterpret_cast<jbyte *>(result.data()));
    if (env->ExceptionCheck()) throw std::runtime_error("native");
    // The llama.cpp template and filesystem interfaces use null-terminated strings.
    std::replace(result.begin(), result.end(), '\0', ' ');
    return result;
}

bool cancelled(void * data) {
    return static_cast<Cancellation *>(data)->load(std::memory_order_relaxed);
}

bool continue_loading(float, void * data) {
    return !cancelled(data);
}

std::vector<llama_token> prompt_tokens(const llama_model * model,
                                       const std::vector<std::string> & roles,
                                       const std::vector<std::string> & contents) {
    const char * chat_template = llama_model_chat_template(model, nullptr);
    if (chat_template == nullptr) throw std::runtime_error("template");

    std::vector<llama_chat_message> chat;
    for (size_t i = 0; i < roles.size(); ++i) {
        chat.push_back({roles[i].c_str(), contents[i].c_str()});
    }
    const int size = llama_chat_apply_template(chat_template, chat.data(), chat.size(), true, nullptr, 0);
    if (size <= 0) throw std::runtime_error("template");
    std::vector<char> prompt(size + 1);
    const int written = llama_chat_apply_template(chat_template, chat.data(), chat.size(), true,
                                                  prompt.data(), static_cast<int>(prompt.size()));
    if (written != size) throw std::runtime_error("template");

    const llama_vocab * vocab = llama_model_get_vocab(model);
    std::vector<llama_token> tokens(context_tokens);
    const int count = llama_tokenize(vocab, prompt.data(), written, tokens.data(), tokens.size(), true, true);
    if (count < 0 || count > context_tokens - output_tokens) throw std::runtime_error("context");
    if (count == 0) throw std::runtime_error("template");
    tokens.resize(count);
    return tokens;
}

void decode(llama_context * context, llama_batch_ext * batch,
            const llama_token * tokens, int count, int start, bool output) {
    llama_batch_ext_clear(batch);
    for (int i = 0; i < count; ++i) {
        const llama_pos pos = start + i;
        const int index = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (index < 0 || !llama_batch_ext_set_pos(batch, index, &pos) ||
            !llama_batch_ext_set_output_logits(batch, index, output && i == count - 1)) {
            throw std::runtime_error("generate");
        }
    }
    if (llama_process(context, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
        throw std::runtime_error("generate");
    }
}

std::string generate(llama_model * model, const std::vector<llama_token> & tokens, Cancellation * request) {
    const int threads = static_cast<int>(std::clamp(std::thread::hardware_concurrency(), 1u, 4u));
    auto params = llama_context_default_params();
    params.n_ctx = context_tokens;
    params.n_batch = batch_tokens;
    params.n_ubatch = batch_tokens;
    params.n_threads = threads;
    params.n_threads_batch = threads;
    params.abort_callback = cancelled;
    params.abort_callback_data = request;
    std::unique_ptr<llama_context, decltype(&llama_free)> context(llama_init_from_model(model, params), llama_free);
    if (!context) throw std::runtime_error("context-init");

    std::unique_ptr<llama_batch_ext, decltype(&llama_batch_ext_free)> batch(
        llama_batch_ext_init(context.get()), llama_batch_ext_free);
    const llama_vocab * vocab = llama_model_get_vocab(model);
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
        llama_sampler_chain_init(llama_sampler_chain_default_params()), llama_sampler_free);
    if (!batch || !sampler) throw std::runtime_error("generate");
    auto * grammar = llama_sampler_init_grammar(vocab, json_grammar, "root");
    if (!grammar) throw std::runtime_error("grammar");
    llama_sampler_chain_add(sampler.get(), grammar);
    llama_sampler_chain_add(sampler.get(), llama_sampler_init_greedy());

    const int prompt_size = static_cast<int>(tokens.size());
    for (int pos = 0; pos < prompt_size; pos += batch_tokens) {
        if (cancelled(request)) throw std::runtime_error("cancelled");
        const int count = std::min(batch_tokens, prompt_size - pos);
        decode(context.get(), batch.get(), tokens.data() + pos, count, pos, pos + count == prompt_size);
    }

    std::string result;
    std::vector<char> piece(128);
    for (int i = 0; i <= output_tokens; ++i) {
        if (cancelled(request)) throw std::runtime_error("cancelled");
        const llama_token token = llama_sampler_sample(sampler.get(), context.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) return result;
        if (i == output_tokens) break;
        int length = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
        if (length < 0) {
            piece.resize(-length);
            length = llama_token_to_piece(vocab, token, piece.data(), piece.size(), 0, false);
        }
        if (length < 0) throw std::runtime_error("generate");
        result.append(piece.data(), length);
        decode(context.get(), batch.get(), &token, 1, prompt_size + i, true);
    }
    throw std::runtime_error("output-limit");
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_meh_ai_inference_local_LlamaJni_newRequest(JNIEnv * env, jobject) {
    try {
        return reinterpret_cast<jlong>(new Cancellation(false));
    } catch (const std::exception &) {
        fail(env, "native");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_meh_ai_inference_local_LlamaJni_cancelRequest(JNIEnv *, jobject, jlong request) {
    reinterpret_cast<Cancellation *>(request)->store(true, std::memory_order_relaxed);
}

extern "C" JNIEXPORT void JNICALL
Java_com_meh_ai_inference_local_LlamaJni_freeRequest(JNIEnv *, jobject, jlong request) {
    delete reinterpret_cast<Cancellation *>(request);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_meh_ai_inference_local_LlamaJni_load(JNIEnv * env, jobject, jbyteArray path, jlong request) {
    try {
        static const bool initialized = [] { llama_backend_init(); return true; }();
        (void) initialized;
        auto params = llama_model_default_params();
        params.n_gpu_layers = 0;
        params.progress_callback = continue_loading;
        params.progress_callback_user_data = reinterpret_cast<void *>(request);
        auto * model = llama_model_load_from_file(bytes(env, path).c_str(), params);
        if (!model) throw std::runtime_error("load");
        return reinterpret_cast<jlong>(model);
    } catch (const std::exception &) {
        fail(env, "load");
        return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_meh_ai_inference_local_LlamaJni_freeModel(JNIEnv *, jobject, jlong model) {
    llama_model_free(reinterpret_cast<llama_model *>(model));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_meh_ai_inference_local_LlamaJni_generate(JNIEnv * env, jobject, jlong handle,
                                                jobjectArray inputs, jlong request) {
    try {
        std::vector<std::string> roles;
        std::vector<std::string> contents;
        for (jsize i = 0; i < env->GetArrayLength(inputs); ++i) {
            auto input = static_cast<jbyteArray>(env->GetObjectArrayElement(inputs, i));
            auto text = bytes(env, input);
            env->DeleteLocalRef(input);
            (i % 2 == 0 ? roles : contents).push_back(std::move(text));
        }
        auto * model = reinterpret_cast<llama_model *>(handle);
        const auto tokens = prompt_tokens(model, roles, contents);
        const auto result = generate(model, tokens, reinterpret_cast<Cancellation *>(request));
        auto output = env->NewByteArray(static_cast<jsize>(result.size()));
        if (output != nullptr) {
            env->SetByteArrayRegion(output, 0, static_cast<jsize>(result.size()),
                                    reinterpret_cast<const jbyte *>(result.data()));
        }
        return output;
    } catch (const std::runtime_error & error) {
        fail(env, error.what());
        return nullptr;
    } catch (const std::exception &) {
        fail(env, "native");
        return nullptr;
    }
}
