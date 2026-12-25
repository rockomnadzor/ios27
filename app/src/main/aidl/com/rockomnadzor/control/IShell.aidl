package com.rockomnadzor.control;

interface IShell {
    String exec(String command) = 1;
    void destroy() = 16777114;
}
