// SPDX-License-Identifier: Apache-2.0
// Text-only, source-built child process. No network, tools, shell or downloaded code.
#include <bmoe/session.h>
#include <bmoe/run_error.h>
#include <nlohmann/json.hpp>
#include <atomic>
#include <condition_variable>
#include <chrono>
#include <deque>
#include <fstream>
#include <iostream>
#include <mutex>
#include <thread>
#include <unistd.h>
#include <sys/resource.h>
#ifdef __linux__
#include <sys/prctl.h>
#include <signal.h>
#endif
#include "lab/plan.h"
using json = nlohmann::json;
namespace {
constexpr size_t max_line = 262144, max_text = 131072;
std::mutex output_mu, input_mu;
std::condition_variable changed;
std::atomic<bool> closing{false}, load_stop{false};
struct Job { json data; std::atomic<bool> stop{false}; explicit Job(json d): data(std::move(d)) {} };
std::shared_ptr<Job> queued, active;
void emit(json value) { std::lock_guard<std::mutex> l(output_mu); std::cout << value.dump() << '\n' << std::flush; }
void shutdown() {
    closing = true; load_stop = true;
    { std::lock_guard<std::mutex> l(input_mu); if (queued) queued->stop = true; if (active) active->stop = true; }
    changed.notify_all();
}
void reader() {
    try {
        std::string line; char c;
        while (std::cin.get(c)) {
            if (c != '\n') { if (line.size() == max_line) throw std::runtime_error("Request too large"); line += c; continue; }
            auto d = json::parse(line); line.clear();
            const std::string op = d.at("op").get<std::string>();
            if (op == "close") { shutdown(); return; }
            auto id = d.at("id").get<int64_t>();
            if (op == "cancel") {
                if (id == 0) load_stop = true;
                std::lock_guard<std::mutex> l(input_mu);
                if (active && active->data.at("id") == id) active->stop = true;
                if (queued && queued->data.at("id") == id) queued->stop = true;
            } else if (op == "generate" && id > 0) {
                std::lock_guard<std::mutex> l(input_mu);
                if (queued || closing) throw std::runtime_error("Concurrent request refused");
                queued = std::make_shared<Job>(std::move(d)); changed.notify_one();
            } else throw std::runtime_error("Unsupported request");
        }
        if (!line.empty()) throw std::runtime_error("Incomplete request");
    } catch (const std::exception &) { emit({{"id",-1},{"event","error"},{"fatal",true},{"message","Invalid native request"}}); }
    shutdown();
}
// Token text may end in an incomplete UTF-8 codepoint. Only publish complete prefixes.
std::string utf8_prefix(const std::string &s) {
    if (s.size() > max_text) throw std::runtime_error("Answer exceeds native text limit");
    size_t i = 0;
    while (i < s.size()) {
        unsigned char c = s[i]; size_t n = c < 0x80 ? 1 : (c >= 0xc2 && c <= 0xdf ? 2 : (c >= 0xe0 && c <= 0xef ? 3 : (c >= 0xf0 && c <= 0xf4 ? 4 : 0)));
        if (!n) throw std::runtime_error("Invalid answer encoding");
        if (i+n > s.size()) return s.substr(0,i);
        for (size_t j=1;j<n;++j) if ((static_cast<unsigned char>(s[i+j]) & 0xc0) != 0x80) throw std::runtime_error("Invalid answer encoding");
        if (n>=3) { unsigned char d=s[i+1]; if ((c==0xe0 && d<0xa0)||(c==0xed && d>=0xa0)||(c==0xf0 && d<0x90)||(c==0xf4 && d>=0x90)) throw std::runtime_error("Invalid answer encoding"); }
        i += n;
    }
    return s;
}
long available_kib() { std::ifstream in("/proc/meminfo"); std::string k, rest; long v; while(in >> k >> v) { std::getline(in,rest); if(k=="MemAvailable:") return v; } return -1; }
long peak_rss_kib() { struct rusage usage{}; return getrusage(RUSAGE_SELF, &usage) == 0 ? usage.ru_maxrss : 0; }
}
int main(int argc, char **argv) {
#ifdef DATAEATER_MOE_LAB
    if (argc != 4 && argc != 5) return 2;
    const std::string op = argv[2];
    if (op != "plan" && op != "run" && op != "stream") return 2;
    lab::Plan selected;
    long budget = 0;
    try {
        budget = lab::parseBudget(argv[3]);
        if (op != "plan") budget = std::min(budget, available_kib() / 1024);
        json report;
        const int streamWidth = argc == 5 ? lab::parseWidth(argv[4]) : 4;
        selected = lab::inspect(argv[1], budget, op == "stream", report, streamWidth);
        emit(report);
        if (op == "plan") return 0;
        if (!selected.width || available_kib() / 1024 < selected.needed)
            throw std::runtime_error("Insufficient memory for this plan");
    } catch (const std::exception &e) {
        emit({{"id",0},{"event","error"},{"fatal",true},{"message",e.what()}});
        return 2;
    }
    const int cache = selected.cache, width = selected.width;
    const bool stream = selected.stream;
#else
    if (argc < 2 || argc > 4) return 2;
    const std::string profile = argc >= 3 ? argv[2] : "baseline";
    const bool adaptive = profile == "adaptive";
    if (adaptive != (argc == 4)) return 2;
    lab::Plan selected;
    long adaptiveBudget = 0;
    if (adaptive) {
        try {
            adaptiveBudget = std::min(lab::parseBudget(argv[3]), available_kib() / 1024);
            if (adaptiveBudget < 2048) throw std::runtime_error("Close other apps before loading GGUF");
            json report;
            selected = lab::inspect(argv[1], adaptiveBudget, false, report, 64, true);
            if (!selected.width || selected.needed > available_kib() / 1024)
                throw std::runtime_error("This GGUF needs about " + std::to_string(selected.needed)
                    + " MiB available. Close other apps or select a smaller file.");
            emit(report);
        } catch (const std::exception &e) {
            emit({{"id",0},{"event","error"},{"fatal",true},{"message",e.what()}});
            return 2;
        }
    }
    const bool stream = !adaptive || selected.stream;
    const bool lfm = profile == "lfm-auto" || profile == "lfm-stream";
    if (!adaptive && !lfm && profile != "baseline" && profile != "batch8" && profile != "cache1536") return 2;
    // Bound the production planner to the two measured LFM2 streaming configurations.
    // Recheck headroom here because Android and the kernel can report different values.
    const long budget = adaptive ? adaptiveBudget : lfm ? (profile == "lfm-auto" && available_kib() >= 4135L * 1024 ? 4135 : 3072) : 0;
    const int cache = adaptive ? selected.cache : (budget == 4135 || profile == "cache1536") ? 1536 : 0;
    const int width = adaptive ? selected.width : lfm ? 64 : profile == "batch8" ? 8 : 4;
    const long minimum_mib = adaptive ? selected.needed : lfm ? budget : cache ? 7680 : width == 8 ? 6656 : 0;
    if (minimum_mib && available_kib() < minimum_mib * 1024) {
        emit({{"id",0},{"event","error"},{"fatal",true},{"message","Insufficient available memory. Close other apps and reload the model."}});
        return 2;
    }
#endif
#ifdef __linux__
    const auto parent = getppid(); prctl(PR_SET_PDEATHSIG, SIGKILL); if (getppid() != parent) return 2;
#endif
    // EOF/close wakes all native stop flags. Owner closes stdin before joining us.
    std::thread input(reader);
    std::atomic<bool> ended{false};
    const auto started = std::chrono::steady_clock::now();
    std::thread guard([&] {
        while(!ended) {
            const auto kb = available_kib();
            if (budget) {
                const auto used = lab::footprintKiB();
                if (used < 0 || used > budget * 1024 || kb < lab::reserve * 1024) {
                    emit({{"id",-1},{"event","error"},{"fatal",true},{"message","Model stopped to protect available memory"}});
                    shutdown();
                    break;
                }
            }
            if (kb > 0 && kb < 768*1024) { emit({{"id",-1},{"event","error"},{"fatal",true},{"message","Not enough free memory; model stopped"}}); shutdown(); break; }
            if (std::chrono::steady_clock::now()-started > std::chrono::hours(2)) { shutdown(); break; }
            std::this_thread::sleep_for(std::chrono::milliseconds(250));
        }
    });
    int result=0;
    try {
        bmoe::SessionConfig cfg;
        cfg.model_path = argv[1]; cfg.n_threads = 4; cfg.n_threads_batch = 4;
        cfg.n_ctx = 4096; cfg.n_batch = 4096; cfg.n_ubatch = width; cfg.ctx_checkpoints = 0;
        cfg.chatml = true; cfg.n_expert_used = 0; cfg.n_gpu_layers = 0;
        cfg.moe.enabled = stream; cfg.moe.cache_mb = cache; cfg.moe.io_threads = 4; cfg.moe.overlap = true;
        cfg.moe.dense_mapped = selected.mapped;
#ifndef DATAEATER_MOE_LAB
        if (lfm) {
            json report;
            const auto plan = lab::inspect(argv[1], budget, true, report, width);
            if (plan.arch != "lfm2moe" || plan.routed != 4 || plan.width != width ||
                plan.cache != cache || !plan.stream || !plan.mapped.empty() ||
                available_kib() < plan.needed * 1024)
                throw std::runtime_error("LFM2 streaming plan unavailable. Close other apps and reload.");
        }
#endif
        cfg.stop = &load_stop;
        emit({{"id",0},{"event","loading"}});
        std::string error; auto session = bmoe::Session::open(cfg,error);
        if (!session) throw std::runtime_error(error);
        if (selected.width && (session->arch() != selected.arch || session->n_expert_used() != int(selected.routed)))
            throw std::runtime_error("Opened model differs from inspected routing");
        if (closing || load_stop) throw std::runtime_error("Model loading stopped");
        emit({{"id",0},{"event","ready"},{"context",4096},{"cacheMiB",cache},{"microbatch",width},{"arch",session->arch()},{"expertsPerLayer",session->n_expert_used()},{"peakRssKiB",peak_rss_kib()}});
        while(!closing) {
            std::shared_ptr<Job> job;
            { std::unique_lock<std::mutex> l(input_mu); changed.wait(l,[]{return queued || closing;}); if(closing) break; job=queued; queued.reset(); active=job; }
            auto id=job->data.at("id").get<int64_t>(); bool fatal=false;
            try {
                bmoe::GenerateRequest req;
                req.think=false; req.reasoning_effort="off"; req.clear_kv=true; req.stop=&job->stop;
                if (selected.arch == "gpt-oss") { req.think=true; req.reasoning_effort="low"; }
                req.n_predict=job->data.at("maxTokens").get<int>();
                if(req.n_predict<1 || req.n_predict>768) throw std::runtime_error("Invalid output budget");
                const auto &messages=job->data.at("messages");
                if(!messages.is_array() || messages.empty() || messages.size()>64) throw std::runtime_error("Invalid conversation");
                size_t bytes=0;
                for(const auto &m:messages) {
                    bmoe::ChatMessage msg; msg.role=m.at("role").get<std::string>(); msg.content=m.at("content").get<std::string>(); bytes+=msg.content.size();
                    if((msg.role!="user" && msg.role!="assistant" && msg.role!="system") || bytes>max_text) throw std::runtime_error("Conversation exceeds native limits");
                    req.messages.push_back(std::move(msg));
                }
                std::string rendered;
                if(!session->render_chat(req,rendered,error)) throw std::runtime_error("Model chat template refused this conversation");
                auto tokens=session->tokenize(rendered,true,true);
                const int limit=cfg.n_ctx-req.n_predict-8;
                if(tokens.size()>=static_cast<size_t>(limit)) {
                    emit({{"id",id},{"event","error"},{"fatal",false},{"message","Input token ids are too long: "+std::to_string(tokens.size())+" >= "+std::to_string(limit)}});
                } else if(job->stop) emit({{"id",id},{"event","done"},{"cancelled",true}});
                else {
                    req.on_prefill=[&](const bmoe::PrefillProgress &p){emit({{"id",id},{"event","prefill"},{"processed",p.processed},{"total",p.total}});};
                    std::string sent;
                    auto publish=[&](const std::string &text) {
                        auto complete=utf8_prefix(text);
                        if(complete.compare(0,sent.size(),sent)!=0) throw std::runtime_error("Model revised streamed text");
                        if(complete.size()>sent.size()) { emit({{"id",id},{"event","text"},{"text",complete.substr(sent.size())}}); sent=std::move(complete); }
                    };
                    auto answer=session->generate(req,[&](const bmoe::TokenMetrics &t){publish(t.text);});
                    if(!answer.ok) {
                        fatal=!bmoe::run_error_recoverable(answer.error_kind);
                        emit({{"id",id},{"event","error"},{"fatal",fatal},{"message",answer.error}});
                    } else {
                        publish(answer.generated_text);
                        const auto &m = answer.summary;
                        emit({{"id",id},{"event","done"},{"cancelled",answer.cancelled},
                              {"promptTokens",m.n_prompt},{"prefillSeconds",m.prefill_seconds},
                              {"prefillCpuSeconds",m.prefill_cpu_seconds},{"prefillReadMiB",m.prefill_read_mib},
                              {"prefillIoSeconds",m.prefill_io_seconds},{"prefillStallSeconds",m.prefill_stall_seconds},
                              {"tokens",m.n_generated},{"decodeSeconds",m.gen_seconds},
                              {"tokensPerSecond",m.tokens_per_second},{"decodeReadMiB",m.moe_read_mib},
                              {"decodeWaitSecondsPerToken",m.moe_flash_wait_s_per_token},
                              {"decodeCacheHitPct",m.cache_hit_decode_pct},{"cacheResidentMiB",m.cache_resident_mib},
                              {"cacheBudgetMiB",m.cache_budget_mib},{"peakRssKiB",peak_rss_kib()}});
                    }
                }
            } catch(const std::exception &e) { fatal=true; emit({{"id",id},{"event","error"},{"fatal",true},{"message",e.what()}}); }
            { std::lock_guard<std::mutex> l(input_mu); active.reset(); }
            if(fatal) { result=1; break; }
        }
    } catch(const std::exception &e) { emit({{"id",0},{"event","error"},{"fatal",true},{"message",e.what()}}); result=1; }
    ended=true; shutdown(); guard.join();
    // Do not wait for an untrusted/stalled parent to close its writer after fatal errors.
    if(input.joinable()) input.detach();
    std::cout.flush(); std::_Exit(result);
}
