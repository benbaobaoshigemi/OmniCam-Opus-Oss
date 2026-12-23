#include "../../app/src/main/cpp/capture_output_state.h"
#include <cassert>
#include <string>
enum class Output { Main, Quick };
int main() {
    using K = CaptureOutputIdentity<Output>;
    CaptureOutputStore<K, std::string, 4> store;
    K main{100, 110, Output::Main}, quick{100, 110, Output::Quick};
    K otherRef{100, 120, Output::Main}, next{101, 110, Output::Main};
    store.put(main, "main"); store.put(quick, "quick");
    store.put(otherRef, "reference"); store.put(next, "next");
    assert(store.find(main) == "main" && store.find(quick) == "quick");
    store.put(quick, "stock");
    assert(store.find(quick) == "stock" && store.find(main) == "main");
    assert(store.find(otherRef) == "reference" && store.find(next) == "next");
    assert(!store.find(std::nullopt));
    store.put(K{105, 120, Output::Quick}, "future");
    assert(!store.find(main) && store.find(next) == "next");
}
