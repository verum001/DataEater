// SPDX-License-Identifier: Apache-2.0
#pragma once
#include <bmoe/probe.h>
#include <bmoe/session.h>
#include <nlohmann/json.hpp>
#include <algorithm>
#include <charconv>
#include <fstream>
#include <vector>
#include <stdexcept>
#include <string>

namespace lab {
using json = nlohmann::json;
constexpr int context = 4096;
constexpr long reserve = 1536; // MiB left for Android, the parent and unmodelled allocations
constexpr long mib(uint64_t bytes) { return long(bytes >> 20) + ((bytes & 1048575) != 0); }

struct Plan {
    Plan() = default;
    Plan(int batch, int mb, bool streamed, long minimum)
        : width(batch), cache(mb), stream(streamed), needed(minimum) {}
    int width = 0, cache = 0;
    bool stream = false;
    long needed = 0;
    std::vector<std::string> mapped;
    std::string arch;
    unsigned routed = 0;
    const char * mode() const {
        return !width ? "declined" : !stream ? "resident" : cache ? "cached" : "stream";
    }
};

// The file size, not the active parameter count, sets the full-residency threshold.
// Bound scratch for three layers of streamed experts. Do not force sub-floor caches.
inline Plan choose(long budget, long full, long fixed, long layer, long cycle,
                   long experts, bool forceStream) {
    if (budget <= reserve || fixed <= 0 || full < fixed || layer <= 0 ||
        cycle <= 0 || experts <= 0) return {};
    if (!forceStream && full <= budget - reserve)
        return {64, 0, false, full + reserve};
    const long base = reserve + fixed + 3 * layer;
    if (base > budget) return {0, 0, false, base};
    const long room = std::min({budget - base, experts, 3072L});
    const long floor = std::max<long>(bmoe::MoeStreamConfig::cache_min_mb, cycle + 1);
    const int cache = room >= floor ? int(room) : 0;
    return {4, cache, true, base + cache};
}

// Sample process memory separately from the whole-system pressure guard.
// File-backed RSS is reclaimable, but counting it keeps trials conservative.
inline long footprintKiB() {
    std::ifstream in("/proc/self/status");
    std::string key, rest;
    long rss = -1, swap = 0;
    while (in >> key) {
        if (key == "VmRSS:") in >> rss;
        if (key == "VmSwap:") in >> swap;
        std::getline(in, rest);
    }
    return rss < 0 ? -1 : rss + swap;
}

inline long parseBudget(const std::string &s) {
    long value = 0;
    const auto end = s.data() + s.size();
    auto r = std::from_chars(s.data(), end, value);
    if (r.ec != std::errc{} || r.ptr != end || value < 1 || value > 1048576)
        throw std::invalid_argument("Invalid MiB ceiling");
    return value;
}

inline int parseWidth(const std::string &value) {
    for (int width : {4, 8, 16, 32, 64})
        if (value == std::to_string(width)) return width;
    throw std::invalid_argument("Streaming microbatch must be 4, 8, 16, 32 or 64");
}

inline Plan inspect(const char *path, long budget, bool forceStream, json &report, int streamWidth, bool allowDense = false) {
    const auto header = bmoe::probe_gguf_header(path);
    const bool dense = allowDense && !header.n_expert && !header.n_expert_used;
    if (!header.ok || header.split_count > 1 || header.split_no > 0 || header.reads_target ||
        (!header.type.empty() && header.type != "model") || header.arch.empty() ||
        header.n_block <= 0 || header.n_vocab <= 0 ||
        (!dense && (header.n_expert_used <= 0 || header.n_expert_used > header.n_expert || header.n_expert < 2)))
        throw std::runtime_error("Expected a complete single-file text GGUF with a tokenizer");
    const auto layers = bmoe::probe_engine_layers(path);
    if (!layers) throw std::runtime_error("Backend does not recognize this architecture");
    const auto m = bmoe::probe_model(path, layers);
    if (!m.ok || m.arch != header.arch || m.is_moe == dense ||
        (!dense && (!m.n_moe_layer || !m.token_cycle_bytes)) ||
        m.n_expert_used != unsigned(header.n_expert_used))
        throw std::runtime_error("Unsupported expert layout");
    const auto hw = bmoe::probe_hardware(path);
    // Size both paths conservatively using the wider graph, with the session's KV types.
    const bmoe::SessionConfig cfg;
    const auto fit = bmoe::probe_placement(path, m, hw, context, 64, cfg.cache_type_k,
                                          cfg.cache_type_v, {}, nullptr, true);
    if (!fit.fitted || !fit.host_resident_bytes || fit.n_ctx != context ||
        (!dense && fit.host_expert_layers.size() != m.n_moe_layer))
        throw std::runtime_error("Cannot size the CPU working set");
    const long fixed = std::max(mib(fit.host_resident_bytes),
        mib(m.dense_bytes) + mib(fit.raw_host_context_bytes) + mib(fit.raw_host_compute_bytes));
    const long full = fixed + mib(m.expert_bytes);
    const auto &embedding = m.group(bmoe::WeightGroup::Embedding);
    // Only the streamer's dense loader can exclude named row gathers. Tied output
    // heads must stay resident. Keep 2 GiB headroom for faulted rows on large tables.
    long mapped = 0;
    if (!m.tied_output_head && embedding.row_gatherable && !m.embedding_tensors.empty() &&
        fit.host_table_bytes <= m.dense_bytes && fit.host_table_bytes <= embedding.bytes)
        mapped = std::max(0L, long(fit.host_table_bytes >> 20) - 2048);
    // Dense models need room for the full weight set. Never stream ordinary layers.
    const long resident = full + reserve;
    auto plan = dense ? Plan(resident <= budget ? 64 : 0, 0, false, resident)
                      : choose(budget, full, fixed - mapped,
        mib(m.largest_expert_layer_bytes), mib(m.token_cycle_bytes), mib(m.expert_bytes), forceStream);
    if (plan.stream) plan.width = streamWidth;
    if (mapped && plan.stream) plan.mapped = m.embedding_tensors;
    plan.arch = m.arch;
    plan.routed = m.n_expert_used;
    report = {{"event","plan"},{"arch",m.arch},{"tensorElements",m.n_params},{"tableMiB",mib(fit.host_table_bytes)},{"streamDiscountMiB",mapped},{"activeEstimate",m.n_params_active},
              {"experts",m.n_expert},{"routed",m.n_expert_used},{"expertLayers",m.n_moe_layer},
              {"fileMiB",mib(m.file_bytes)},{"denseMiB",mib(m.dense_bytes)},{"expertMiB",mib(m.expert_bytes)},
              {"cycleMiB",mib(m.token_cycle_bytes)},{"fixedMiB",fixed},{"budgetMiB",budget},
              {"estimatedWithReserveMiB",plan.needed},{"mode",plan.mode()},{"cacheMiB",plan.cache},
              {"microbatch",plan.width},{"context",context}};
    return plan;
}
}
