#include "probe_core.h"
#include <iostream>
#include <optional>
#include <fstream>
#include <sstream>
#include <sys/resource.h>

int main(int argc, char **argv) {
    using namespace studio::tinyqa;
    if (argc!=5) return 2;
    try {
        const int mode=std::stoi(argv[3]), seconds=std::stoi(argv[4]);
        auto report=[](int phase) {
            rusage stats{};
            getrusage(RUSAGE_SELF,&stats);
            std::ifstream smaps("/proc/self/smaps_rollup");
            long pss=-1;
            for(std::string line;std::getline(smaps,line);) {
                if(line.rfind("Pss:",0)==0) {
                    std::istringstream in(line.substr(4)); in>>pss; break;
                }
            }
            std::cout<<"QA_STATS "<<phase<<" "<<stats.ru_maxrss<<" "<<pss<<std::endl;
        };
        report(0);
        const auto r=run(argv[1],argv[2],mode,seconds,[]{},report);
        require(r.effective==mode && r.windows==(seconds+29)/30,"QA_WINDOW_COUNT");
        bool completed_kernel=false, cancellation=false;
        std::optional<Result> would_publish;
        try {
            would_publish=run(argv[1],argv[2],mode,seconds,
                [&] { if(completed_kernel) throw Cancelled{}; },
                [&](int phase) { if(phase==2) completed_kernel=true; });
        } catch(const Cancelled&) { cancellation=true; }
        require(completed_kernel && cancellation && !would_publish,"QA_CANCEL_AFTER_KERNEL");
        report(3);
        std::cout<<"QA_RESULT "<<mode<<" "<<seconds<<" "<<r.windows<<" "<<r.token_count<<" 1"<<std::endl;
        return 0;
    } catch(...) {
        // Never print model paths, transcript content, or exception messages.
        std::cerr<<"QA_FAILED"<<std::endl;
        return 1;
    }
}
