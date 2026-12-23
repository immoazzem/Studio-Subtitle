#include "classic_decode_session.h"
studio::classic::BalancedAlignedResult compile_actual_entry(studio::classic::BalancedDecodeSession& s,const std::vector<float>& mel) {
 return s.decode_committed_aligned(mel,900,{});
}
