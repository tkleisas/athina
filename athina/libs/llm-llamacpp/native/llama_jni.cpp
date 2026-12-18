// JNI bridge between Athina's Kotlin LLM backend and llama.cpp's C API.
//
// Kotlin side:
//   package com.tkleisas.athina.llm.llamacpp
//   internal object LlamaJni {
//       external fun nativeLoad(modelPath: String, threads: Int, contextSize: Int): Long
//       external fun nativeComplete(handle: Long, requestJson: String): String
//       external fun nativeCancel(handle: Long)
//       external fun nativeUnload(handle: Long)
//       external fun nativeVersion(): String
//   }

#include <jni.h>

#include <llama.h>
#include "common.h"
#include "chat.h"

#include <nlohmann/json.hpp>

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <unordered_map>
#include <vector>

namespace {

using json = nlohmann::json;

std::once_flag g_backend_once;

void quiet_log(enum ggml_log_level level, const char * text, void * /* user_data */) {
    if (level >= GGML_LOG_LEVEL_ERROR) {
        fputs(text, stderr);
    }
}

void ensure_backend() {
    std::call_once(g_backend_once, []() {
        llama_log_set(quiet_log, nullptr);
        llama_backend_init();
    });
}

void throw_java(JNIEnv * env, const std::string & message) {
    jclass cls = env->FindClass("java/lang/IllegalStateException");
    if (cls != nullptr) {
        env->ThrowNew(cls, message.c_str());
    }
}

std::u16string utf8_to_utf16(const std::string & input) {
    std::u16string out;
    out.reserve(input.size());
    size_t i = 0;
    while (i < input.size()) {
        unsigned char c = static_cast<unsigned char>(input[i]);
        uint32_t cp = 0;
        size_t extra = 0;
        if (c < 0x80) {
            cp = c;
        } else if ((c & 0xE0) == 0xC0) {
            cp = c & 0x1F;
            extra = 1;
        } else if ((c & 0xF0) == 0xE0) {
            cp = c & 0x0F;
            extra = 2;
        } else if ((c & 0xF8) == 0xF0) {
            cp = c & 0x07;
            extra = 3;
        } else {
            cp = 0xFFFD;
        }
        if (i + extra >= input.size() + (extra == 0 ? 1 : 0)) {
            // truncated sequence
            if (extra > 0 && i + extra >= input.size()) {
                cp = 0xFFFD;
                extra = 0;
            }
        }
        for (size_t k = 1; k <= extra && i + k < input.size(); ++k) {
            cp = (cp << 6) | (static_cast<unsigned char>(input[i + k]) & 0x3F);
        }
        i += extra + 1;
        if (cp <= 0xFFFF) {
            out.push_back(static_cast<char16_t>(cp));
        } else {
            cp -= 0x10000;
            out.push_back(static_cast<char16_t>(0xD800 + (cp >> 10)));
            out.push_back(static_cast<char16_t>(0xDC00 + (cp & 0x3FF)));
        }
    }
    return out;
}

std::string utf16_to_utf8(const jchar * data, jsize length) {
    std::string out;
    out.reserve(static_cast<size_t>(length) * 3 / 2 + 1);
    for (jsize i = 0; i < length; ++i) {
        uint32_t cp = data[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < length) {
            uint32_t low = data[i + 1];
            if (low >= 0xDC00 && low <= 0xDFFF) {
                cp = 0x10000 + ((cp - 0xD800) << 10) + (low - 0xDC00);
                ++i;
            }
        }
        if (cp < 0x80) {
            out.push_back(static_cast<char>(cp));
        } else if (cp < 0x800) {
            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else if (cp < 0x10000) {
            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        } else {
            out.push_back(static_cast<char>(0xF0 | (cp >> 18)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
        }
    }
    return out;
}

std::string from_jstring(JNIEnv * env, jstring value) {
    if (value == nullptr) return {};
    jsize length = env->GetStringLength(value);
    const jchar * chars = env->GetStringChars(value, nullptr);
    std::string result = utf16_to_utf8(chars, length);
    env->ReleaseStringChars(value, chars);
    return result;
}

jstring to_jstring(JNIEnv * env, const std::string & value) {
    std::u16string u16 = utf8_to_utf16(value);
    return env->NewString(reinterpret_cast<const jchar *>(u16.data()), static_cast<jsize>(u16.size()));
}

struct Engine {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    const llama_vocab * vocab = nullptr;
    common_chat_templates_ptr templates;
    std::mutex mu;
    std::atomic<bool> cancel{false};
    int n_ctx = 4096;
    // Tokens currently represented in the KV cache (prompt + decoded generated tokens).
    std::vector<llama_token> cached_tokens;

    ~Engine() {
        templates.reset();
        if (ctx != nullptr) {
            llama_free(ctx);
            ctx = nullptr;
        }
        if (model != nullptr) {
            llama_model_free(model);
            model = nullptr;
        }
    }
};

std::mutex g_registry_mu;
std::unordered_map<jlong, std::shared_ptr<Engine>> g_registry;
std::atomic<jlong> g_next_handle{1};

std::shared_ptr<Engine> find_engine(jlong handle) {
    std::lock_guard<std::mutex> lock(g_registry_mu);
    auto it = g_registry.find(handle);
    return it == g_registry.end() ? nullptr : it->second;
}

jlong jni_load(JNIEnv * env, jclass, jstring jpath, jint threads, jint context_size) {
    try {
        std::string path = from_jstring(env, jpath);
        ensure_backend();
        auto engine = std::make_shared<Engine>();
        engine->n_ctx = std::max(512, static_cast<int>(context_size));

        llama_model_params mp = llama_model_default_params();
        mp.n_gpu_layers = 0;
        engine->model = llama_model_load_from_file(path.c_str(), mp);
        if (engine->model == nullptr) {
            throw std::runtime_error("llama.cpp failed to load model: " + path);
        }
        engine->vocab = llama_model_get_vocab(engine->model);

        llama_context_params cp = llama_context_default_params();
        cp.n_ctx = static_cast<uint32_t>(engine->n_ctx);
        cp.n_batch = static_cast<uint32_t>(std::min(512, engine->n_ctx));
        cp.n_ubatch = static_cast<uint32_t>(std::min(512, engine->n_ctx));
        cp.n_threads = std::max(1, static_cast<int>(threads));
        cp.n_threads_batch = std::max(1, static_cast<int>(threads));
        cp.n_seq_max = 1;
        cp.no_perf = true;
        engine->ctx = llama_init_from_model(engine->model, cp);
        if (engine->ctx == nullptr) {
            throw std::runtime_error("llama.cpp failed to create a context");
        }
        engine->templates = common_chat_templates_init(engine->model, "");
        if (!engine->templates) {
            throw std::runtime_error("llama.cpp could not read the model chat template");
        }

        jlong handle = g_next_handle.fetch_add(1);
        {
            std::lock_guard<std::mutex> lock(g_registry_mu);
            g_registry[handle] = engine;
        }
        return handle;
    } catch (const std::exception & e) {
        throw_java(env, e.what());
        return 0;
    }
}

jstring jni_complete(JNIEnv * env, jclass, jlong handle, jstring jrequest) {
    try {
        auto engine = find_engine(handle);
        if (!engine) throw std::runtime_error("llama.cpp engine is not loaded");
        std::lock_guard<std::mutex> lock(engine->mu);
        engine->cancel.store(false);
        engine->templates = common_chat_templates_init(engine->model, "");

        json req = json::parse(from_jstring(env, jrequest));

        common_chat_templates_inputs inputs;
        inputs.enable_thinking = req.value("enableThinking", false);
        inputs.add_generation_prompt = true;
        for (const auto & jm : req.value("messages", json::array())) {
            common_chat_msg msg;
            msg.role = jm.value("role", "user");
            msg.content = jm.value("content", "");
            if (jm.contains("name") && jm["name"].is_string()) msg.tool_name = jm["name"].get<std::string>();
            if (jm.contains("toolCallId") && jm["toolCallId"].is_string()) msg.tool_call_id = jm["toolCallId"].get<std::string>();
            for (const auto & jc : jm.value("toolCalls", json::array())) {
                common_chat_tool_call tc;
                tc.name = jc.value("name", "");
                tc.arguments = jc.value("arguments", "{}");
                tc.id = jc.value("id", "");
                msg.tool_calls.push_back(std::move(tc));
            }
            inputs.messages.push_back(std::move(msg));
        }
        for (const auto & jt : req.value("tools", json::array())) {
            common_chat_tool tool;
            tool.name = jt.value("name", "");
            tool.description = jt.value("description", "");
            tool.parameters = jt.value("parameters", "{}");
            inputs.tools.push_back(std::move(tool));
        }

        common_chat_session_params session_params;
        session_params.debug = false;
        common_chat_session session(engine->templates.get(), engine->vocab, inputs, session_params);
        const std::string prompt = session.prompt().str();

        const auto t_start = std::chrono::steady_clock::now();

        std::vector<llama_token> prompt_tokens = common_tokenize(engine->vocab, prompt, true, true);
        const int n_prompt = static_cast<int>(prompt_tokens.size());
        if (n_prompt <= 0) throw std::runtime_error("Prompt tokenization produced no tokens");
        if (n_prompt >= engine->n_ctx) {
            throw std::runtime_error("Prompt is too long for the model context (" + std::to_string(n_prompt) +
                                     " tokens, context " + std::to_string(engine->n_ctx) + ")");
        }

        llama_memory_t mem = llama_get_memory(engine->ctx);

        // Reuse the KV cache for the longest common token prefix with the previous generation.
        // If the new prompt simply extends the cached tokens (next turn / tool result), no removal
        // is needed - which also works for hybrid recurrent models such as Qwen3.5.
        size_t common = 0;
        {
            const size_t limit = std::min(engine->cached_tokens.size(), prompt_tokens.size());
            while (common < limit && engine->cached_tokens[common] == prompt_tokens[common]) {
                ++common;
            }
            if (common == prompt_tokens.size()) {
                // Prompt is fully cached: drop its last token so fresh logits can be computed.
                if (common > 0 && common == engine->cached_tokens.size()) {
                    if (llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(common - 1), -1)) {
                        --common;
                    } else {
                        llama_memory_clear(mem, true);
                        engine->cached_tokens.clear();
                        common = 0;
                    }
                } else if (common > 0) {
                    if (!llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(common - 1), -1)) {
                        llama_memory_clear(mem, true);
                        engine->cached_tokens.clear();
                    }
                    --common;
                }
            } else if (common < engine->cached_tokens.size()) {
                // New prompt diverges inside the cached range: trim the tail if supported.
                if (!llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(common), -1)) {
                    llama_memory_clear(mem, true);
                    engine->cached_tokens.clear();
                    common = 0;
                }
            }
            if (common == 0 && engine->cached_tokens.empty()) {
                llama_memory_clear(mem, true);
            }
        }
        const int reused = static_cast<int>(common);

        struct BatchGuard {
            llama_batch_ext * batch;
            explicit BatchGuard(llama_batch_ext * b) : batch(b) {}
            ~BatchGuard() { if (batch) llama_batch_ext_free(batch); }
        };
        llama_batch_ext * raw_batch = llama_batch_ext_init(engine->ctx);
        if (!raw_batch) throw std::runtime_error("llama.cpp failed to create batch");
        BatchGuard batch_guard(raw_batch);

        int n_batch = static_cast<int>(std::min<uint32_t>(512, static_cast<uint32_t>(engine->n_ctx)));
        int pos = reused;
        for (int start = reused; start < n_prompt; start += n_batch) {
            int count = std::min(n_batch, n_prompt - start);
            llama_batch_ext_clear(raw_batch);
            for (int i = 0; i < count; ++i) {
                int32_t idx = llama_batch_ext_add_token(raw_batch, 0, prompt_tokens[start + i]);
                llama_pos p = static_cast<llama_pos>(pos + i);
                llama_batch_ext_set_pos(raw_batch, idx, &p);
                if (start + i == n_prompt - 1) {
                    llama_batch_ext_set_output_logits(raw_batch, idx, true);
                }
            }
            if (llama_process(engine->ctx, LLAMA_PROCESS_TYPE_DECODE, raw_batch) != 0) {
                engine->cached_tokens.clear();
                throw std::runtime_error("llama.cpp prompt evaluation failed");
            }
            pos += count;
        }

        int max_tokens = req.value("maxTokens", 256);
        max_tokens = std::max(1, std::min(max_tokens, engine->n_ctx - n_prompt));
        float temperature = req.value("temperature", 0.3f);
        uint32_t seed = req.value("seed", static_cast<uint32_t>(LLAMA_DEFAULT_SEED));

        llama_sampler_chain_params sparams = llama_sampler_chain_default_params();
        sparams.no_perf = true;
        llama_sampler * sampler = llama_sampler_chain_init(sparams);
        if (!sampler) throw std::runtime_error("llama.cpp failed to create sampler");
        if (temperature <= 0.0f) {
            llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
        } else {
            llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
            llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.95f, 1));
            llama_sampler_chain_add(sampler, llama_sampler_init_min_p(0.05f, 1));
            llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
            llama_sampler_chain_add(sampler, llama_sampler_init_dist(seed));
        }

        std::vector<llama_token> out_tokens;
        out_tokens.reserve(max_tokens);
        bool cancelled = false;
        for (int i = 0; i < max_tokens; ++i) {
            if (engine->cancel.load()) {
                cancelled = true;
                break;
            }
            llama_token tok = llama_sampler_sample(sampler, engine->ctx, -1);
            if (llama_vocab_is_eog(engine->vocab, tok)) break;
            out_tokens.push_back(tok);
            llama_batch_ext_clear(raw_batch);
            int32_t idx = llama_batch_ext_add_token(raw_batch, 0, tok);
            llama_pos p = static_cast<llama_pos>(pos);
            llama_batch_ext_set_pos(raw_batch, idx, &p);
            llama_batch_ext_set_output_logits(raw_batch, idx, true);
            if (llama_process(engine->ctx, LLAMA_PROCESS_TYPE_DECODE, raw_batch) != 0) break;
            ++pos;
        }
        llama_sampler_free(sampler);
        // The KV cache now contains the prompt plus every decoded generated token.
        engine->cached_tokens.assign(prompt_tokens.begin(), prompt_tokens.end());
        engine->cached_tokens.insert(engine->cached_tokens.end(), out_tokens.begin(), out_tokens.end());

        std::string raw_text = common_detokenize(engine->vocab, out_tokens, true);
        std::string content;
        std::string reasoning;
        json tool_calls = json::array();
        try {
            const common_chat_msg & msg = session.finish(common_chat_input_tokenize(engine->vocab, raw_text));
            content = msg.content;
            reasoning = msg.reasoning_content;
            int call_index = 0;
            for (const auto & tc : msg.tool_calls) {
                json jc;
                jc["id"] = tc.id.empty() ? ("call_" + std::to_string(call_index)) : tc.id;
                jc["name"] = tc.name;
                jc["arguments"] = tc.arguments.empty() ? "{}" : tc.arguments;
                tool_calls.push_back(std::move(jc));
                ++call_index;
            }
        } catch (const std::exception &) {
            content = raw_text;
        }
        if (!reasoning.empty()) {
            // keep reasoning out of the spoken content
        }
        const auto t_end = std::chrono::steady_clock::now();
        const long long elapsed_ms = std::chrono::duration_cast<std::chrono::milliseconds>(t_end - t_start).count();

        json resp;
        resp["content"] = content;
        resp["reasoning"] = reasoning;
        resp["toolCalls"] = tool_calls;
        resp["promptTokens"] = n_prompt;
        resp["reusedTokens"] = reused;
        resp["completionTokens"] = static_cast<int>(out_tokens.size());
        resp["elapsedMs"] = elapsed_ms;
        resp["cancelled"] = cancelled;
        return to_jstring(env, resp.dump());
    } catch (const std::exception & e) {
        throw_java(env, e.what());
        return nullptr;
    }
}

void jni_cancel(JNIEnv *, jclass, jlong handle) {
    auto engine = find_engine(handle);
    if (engine) engine->cancel.store(true);
}

void jni_unload(JNIEnv *, jclass, jlong handle) {
    std::shared_ptr<Engine> engine;
    {
        std::lock_guard<std::mutex> lock(g_registry_mu);
        auto it = g_registry.find(handle);
        if (it != g_registry.end()) {
            engine = it->second;
            g_registry.erase(it);
        }
    }
    // Engine is closed when the last in-flight reference is released.
}

jstring jni_version(JNIEnv * env, jclass) {
    return to_jstring(env, "llama.cpp (embedded)");
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_tkleisas_athina_llm_llamacpp_LlamaJni_nativeLoad(
        JNIEnv * env, jclass clazz, jstring path, jint threads, jint context_size) {
    return jni_load(env, clazz, path, threads, context_size);
}

JNIEXPORT jstring JNICALL
Java_com_tkleisas_athina_llm_llamacpp_LlamaJni_nativeComplete(
        JNIEnv * env, jclass clazz, jlong handle, jstring request) {
    return jni_complete(env, clazz, handle, request);
}

JNIEXPORT void JNICALL
Java_com_tkleisas_athina_llm_llamacpp_LlamaJni_nativeCancel(
        JNIEnv * env, jclass clazz, jlong handle) {
    jni_cancel(env, clazz, handle);
}

JNIEXPORT void JNICALL
Java_com_tkleisas_athina_llm_llamacpp_LlamaJni_nativeUnload(
        JNIEnv * env, jclass clazz, jlong handle) {
    jni_unload(env, clazz, handle);
}

JNIEXPORT jstring JNICALL
Java_com_tkleisas_athina_llm_llamacpp_LlamaJni_nativeVersion(
        JNIEnv * env, jclass clazz) {
    return jni_version(env, clazz);
}

}  // extern "C"
