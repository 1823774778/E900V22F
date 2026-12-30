// Android 9 PIE packaged alongside native libraries. One request per process:
// the launcher can reclaim the entire model immediately on cancel or timeout.
#include "llama.h"
#include <cstdio>
#include <iostream>
#include <string>
#include <unistd.h>

int main(int argc, char **argv) {
    alarm(90);
    std::string question;
    if (argc != 2 || !std::getline(std::cin, question) || question.empty() ||
        question.size() > 384 || question.find('<') != std::string::npos) return 1;
    const std::string prompt = "<|im_start|>system\n用中文简短回答，限一句话，不知道就说不知道。<|im_end|>\n"
        "<|im_start|>user\n" + question + "<|im_end|>\n<|im_start|>assistant\n";
    llama_backend_init();
    auto mp = llama_model_default_params();
    mp.n_gpu_layers = 0;
    mp.use_mmap = true;
    auto model = llama_load_model_from_file(argv[1], mp);
    if (!model) return 2;
    llama_token ids[192];
    int count = llama_tokenize(model, prompt.data(), prompt.size(), ids, 192, false, true);
    if (count <= 0) return 3;
    auto cp = llama_context_default_params();
    cp.n_ctx = 256;
    cp.n_batch = cp.n_ubatch = 64;
    cp.n_threads = cp.n_threads_batch = 2;
    auto ctx = llama_new_context_with_model(model, cp);
    if (!ctx) return 4;
    auto sampler = llama_sampler_init_greedy();
    for (int offset = 0; offset < count; offset += 64) {
        if (llama_decode(ctx, llama_batch_get_one(ids + offset, std::min(64, count-offset)))) return 5;
    }
    std::string answer;
    for (int i = 0; i < 64; ++i) {
        auto id = llama_sampler_sample(sampler, ctx, -1);
        if (llama_token_is_eog(model, id)) break;
        char piece[256];
        int n = llama_token_to_piece(model, id, piece, sizeof piece, 0, false);
        if (n < 0) return 6;
        answer.append(piece, n);
        std::cout.write(piece, n).flush();
        if (answer.find_first_of("\n!?") != std::string::npos ||
            answer.find("。") != std::string::npos || answer.find("！") != std::string::npos ||
            answer.find("？") != std::string::npos) break;
        if (llama_decode(ctx, llama_batch_get_one(&id, 1))) return 7;
    }
    llama_sampler_free(sampler);
    llama_free(ctx);
    llama_free_model(model);
    llama_backend_free();
    return answer.empty() ? 8 : 0;
}
