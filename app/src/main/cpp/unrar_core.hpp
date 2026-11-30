#ifndef UNRAR_CORE_HPP
#define UNRAR_CORE_HPP

#include <string>
#include <vector>

struct UnrarEntry {
    std::string name;
    long long size;
    bool dir;
    bool enc;
};

// 返回 0 成功；22 需要密码；24 密码错误；其它为 unrar 错误码
int unrar_list(const std::string& path, const std::string& pwd, std::vector<UnrarEntry>& out);

// onlyName 为空表示全部解压；bytes 累加已解压字节数，count 为解压文件数
int unrar_extract(const std::string& path, const std::string& pwd, const std::string& destDir,
                  const std::string& onlyName, long long* bytes, int* count);

const char* unrar_error_text(int code);

#endif
