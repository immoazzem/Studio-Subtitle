"""Add a deterministic, bounded handshake at the scripted recognizer boundary only."""
from pathlib import Path
src=Path('tools/tinyasr-qa/cue-delivery/scripted_file.cpp').read_text()
def sub(a,b):
    global src
    assert src.count(a)==1,a
    src=src.replace(a,b)
sub('#include "tinyasr.h"', '#include "tinyasr.h"\n#include <chrono>\n#include <thread>\n#include <fstream>')
sub('std::string dir=a.parent_path().parent_path().filename().string();',
    'auto scratch=a.parent_path().parent_path(); must(scratch.filename()=="studio-tinyasr"); std::string dir=scratch.parent_path().filename().string();')
sub('return new tinyasr_models{dir.substr(0,dir.size()-suffix.size()),0};',
    'return new tinyasr_models{scratch.parent_path().string(),0};')
sub('if(f->mode=="ok")', '''namespace fs=std::filesystem;
    const auto cache=fs::path(f->mode);
    { std::ofstream marker(cache/"at-finish"); marker << "two pushes drained"; must(marker.good()); }
    const auto deadline=std::chrono::steady_clock::now()+std::chrono::seconds(30);
    while(!fs::exists(cache/"release-finish") && std::chrono::steady_clock::now()<deadline)
        std::this_thread::sleep_for(std::chrono::milliseconds(10));
    must(fs::exists(cache/"release-finish"));
    f->mode=cache.filename().string().substr(0,cache.filename().string().find('-'));
    if(f->mode=="ok")''')
Path('tools/tinyasr-qa/vm-failure/scripted.cpp').write_text(src)
