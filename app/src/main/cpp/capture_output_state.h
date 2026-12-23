#pragma once
#include <cstddef>
#include <cstdint>
#include <optional>
#include <utility>
#include <vector>

template<class Output>
struct CaptureOutputIdentity {
    int64_t shot = 0, sensor = 0;
    Output path;
    bool operator==(const CaptureOutputIdentity &other) const {
        return shot == other.shot && sensor == other.sensor && path == other.path;
    }
};

// Synchronization belongs to the caller. Only an exact key may replace an output.
template<class Key, class Value, size_t Limit>
class CaptureOutputStore {
public:
    static_assert(Limit > 0);
    void put(const Key &key, Value value) {
        for (auto &item : records) if (item.first == key) {
            item.second = std::move(value);
            return;
        }
        if (records.size() == Limit) records.erase(records.begin());
        records.emplace_back(key, std::move(value));
    }
    std::optional<Value> find(const std::optional<Key> &key) const {
        if (!key) return std::nullopt;
        for (const auto &item : records) if (item.first == *key) return item.second;
        return std::nullopt;
    }
private:
    std::vector<std::pair<Key, Value>> records;
};
