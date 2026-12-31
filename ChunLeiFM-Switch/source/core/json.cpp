#include "json.h"

#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <cmath>
#include <algorithm>

namespace json {

const Value* Value::find(const std::string& key) const {
    if (type != Object) return nullptr;
    for (const auto& kv : obj) {
        if (kv.first == key) return &kv.second;
    }
    return nullptr;
}

const Value* Value::at(size_t i) const {
    if (type != Array) return nullptr;
    if (i >= arr.size()) return nullptr;
    return &arr[i];
}

static std::string stringifyScalar(const Value& v) {
    switch (v.type) {
        case Value::String: return v.strVal;
        case Value::Number: {
            if (std::floor(v.numVal) == v.numVal && std::fabs(v.numVal) < 1e15) {
                char buf[32];
                snprintf(buf, sizeof(buf), "%.0f", v.numVal);
                return buf;
            }
            char buf[64];
            snprintf(buf, sizeof(buf), "%g", v.numVal);
            return buf;
        }
        case Value::Bool: return v.boolVal ? "true" : "false";
        default: return "";
    }
}

std::string Value::str(const std::string& key, const std::string& def) const {
    const Value* v = find(key);
    if (!v || v->type == Null) return def;
    if (v->type == String) return v->strVal;
    if (v->type == Number || v->type == Bool) {
        std::string s = stringifyScalar(*v);
        return s.empty() ? def : s;
    }
    return def;
}

double Value::num(const std::string& key, double def) const {
    const Value* v = find(key);
    if (!v || v->type == Null) return def;
    if (v->type == Number) return v->numVal;
    if (v->type == String) return strtod(v->strVal.c_str(), nullptr);
    return def;
}

long long Value::integer(const std::string& key, long long def) const {
    const Value* v = find(key);
    if (!v || v->type == Null) return def;
    if (v->type == Number) return (long long)v->numVal;
    if (v->type == String) return atoll(v->strVal.c_str());
    return def;
}

bool Value::flag(const std::string& key, bool def) const {
    const Value* v = find(key);
    if (!v || v->type == Null) return def;
    if (v->type == Bool) return v->boolVal;
    if (v->type == Number) return v->numVal != 0;
    if (v->type == String) return v->strVal == "true" || v->strVal == "1";
    return def;
}

std::string Value::asString(const std::string& def) const {
    if (type == String) return strVal;
    if (type == Number || type == Bool) {
        std::string s = stringifyScalar(*this);
        return s.empty() ? def : s;
    }
    return def;
}

double Value::asNumber(double def) const {
    if (type == Number) return numVal;
    if (type == String) return strtod(strVal.c_str(), nullptr);
    return def;
}

long long Value::asInt(long long def) const {
    if (type == Number) return (long long)numVal;
    if (type == String) return atoll(strVal.c_str());
    return def;
}

bool Value::asBool(bool def) const {
    if (type == Bool) return boolVal;
    if (type == Number) return numVal != 0;
    if (type == String) return strVal == "true" || strVal == "1";
    return def;
}

Value Value::makeNull() { return Value(); }
Value Value::makeBool(bool b) { Value v; v.type = Bool; v.boolVal = b; return v; }
Value Value::makeNumber(double n) { Value v; v.type = Number; v.numVal = n; return v; }
Value Value::makeString(const std::string& s) { Value v; v.type = String; v.strVal = s; return v; }
Value Value::makeArray() { Value v; v.type = Array; return v; }
Value Value::makeObject() { Value v; v.type = Object; return v; }

void Value::set(const std::string& key, Value v) {
    if (type != Object) {
        type = Object;
        obj.clear();
    }
    for (auto& kv : obj) {
        if (kv.first == key) {
            kv.second = std::move(v);
            return;
        }
    }
    obj.emplace_back(key, std::move(v));
}

void Value::push(Value v) {
    if (type != Array) {
        type = Array;
        arr.clear();
    }
    arr.push_back(std::move(v));
}

static void dumpString(const std::string& s, std::string& out) {
    out.push_back('"');
    for (unsigned char c : s) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out.push_back((char)c);
                }
        }
    }
    out.push_back('"');
}

static void dumpValue(const Value& v, std::string& out) {
    switch (v.type) {
        case Value::Null: out += "null"; break;
        case Value::Bool: out += v.boolVal ? "true" : "false"; break;
        case Value::Number: out += stringifyScalar(v); break;
        case Value::String: dumpString(v.strVal, out); break;
        case Value::Array: {
            out.push_back('[');
            for (size_t i = 0; i < v.arr.size(); i++) {
                if (i) out.push_back(',');
                dumpValue(v.arr[i], out);
            }
            out.push_back(']');
            break;
        }
        case Value::Object: {
            out.push_back('{');
            for (size_t i = 0; i < v.obj.size(); i++) {
                if (i) out.push_back(',');
                dumpString(v.obj[i].first, out);
                out.push_back(':');
                dumpValue(v.obj[i].second, out);
            }
            out.push_back('}');
            break;
        }
    }
}

std::string Value::dump() const {
    std::string out;
    dumpValue(*this, out);
    return out;
}

// ---------------------------------------------------------------------------
// 解析器
// ---------------------------------------------------------------------------
namespace {

class Parser {
public:
    explicit Parser(const std::string& s) : s_(s) {}

    bool parseAll(Value& out) {
        skipWs();
        if (!parseValue(out, 0)) return false;
        skipWs();
        return pos_ == s_.size();
    }

private:
    const std::string& s_;
    size_t pos_ = 0;

    void skipWs() {
        while (pos_ < s_.size()) {
            char c = s_[pos_];
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos_++;
            else break;
        }
    }

    static void appendUtf8(std::string& out, unsigned int cp) {
        if (cp < 0x80) {
            out.push_back((char)cp);
        } else if (cp < 0x800) {
            out.push_back((char)(0xC0 | (cp >> 6)));
            out.push_back((char)(0x80 | (cp & 0x3F)));
        } else if (cp < 0x10000) {
            out.push_back((char)(0xE0 | (cp >> 12)));
            out.push_back((char)(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back((char)(0x80 | (cp & 0x3F)));
        } else {
            out.push_back((char)(0xF0 | (cp >> 18)));
            out.push_back((char)(0x80 | ((cp >> 12) & 0x3F)));
            out.push_back((char)(0x80 | ((cp >> 6) & 0x3F)));
            out.push_back((char)(0x80 | (cp & 0x3F)));
        }
    }

    bool parseHex4(unsigned int& out) {
        if (pos_ + 4 > s_.size()) return false;
        unsigned int v = 0;
        for (int i = 0; i < 4; i++) {
            char c = s_[pos_ + i];
            v <<= 4;
            if (c >= '0' && c <= '9') v |= (unsigned)(c - '0');
            else if (c >= 'a' && c <= 'f') v |= (unsigned)(c - 'a' + 10);
            else if (c >= 'A' && c <= 'F') v |= (unsigned)(c - 'A' + 10);
            else return false;
        }
        pos_ += 4;
        out = v;
        return true;
    }

    bool parseString(std::string& out) {
        if (pos_ >= s_.size() || s_[pos_] != '"') return false;
        pos_++;
        while (pos_ < s_.size()) {
            char c = s_[pos_++];
            if (c == '"') return true;
            if (c == '\\') {
                if (pos_ >= s_.size()) return false;
                char e = s_[pos_++];
                switch (e) {
                    case '"': out.push_back('"'); break;
                    case '\\': out.push_back('\\'); break;
                    case '/': out.push_back('/'); break;
                    case 'b': out.push_back('\b'); break;
                    case 'f': out.push_back('\f'); break;
                    case 'n': out.push_back('\n'); break;
                    case 'r': out.push_back('\r'); break;
                    case 't': out.push_back('\t'); break;
                    case 'u': {
                        unsigned int cp = 0;
                        if (!parseHex4(cp)) return false;
                        if (cp >= 0xD800 && cp <= 0xDBFF) {
                            // 代理对
                            if (pos_ + 1 < s_.size() && s_[pos_] == '\\' && s_[pos_ + 1] == 'u') {
                                size_t save = pos_;
                                pos_ += 2;
                                unsigned int lo = 0;
                                if (parseHex4(lo) && lo >= 0xDC00 && lo <= 0xDFFF) {
                                    cp = 0x10000 + ((cp - 0xD800) << 10) + (lo - 0xDC00);
                                } else {
                                    pos_ = save;
                                }
                            }
                        }
                        appendUtf8(out, cp);
                        break;
                    }
                    default:
                        return false;
                }
            } else {
                out.push_back(c);
            }
        }
        return false;
    }

    bool parseNumber(Value& out) {
        size_t start = pos_;
        if (pos_ < s_.size() && (s_[pos_] == '-' || s_[pos_] == '+')) pos_++;
        bool digits = false;
        while (pos_ < s_.size() && s_[pos_] >= '0' && s_[pos_] <= '9') { pos_++; digits = true; }
        if (pos_ < s_.size() && s_[pos_] == '.') {
            pos_++;
            while (pos_ < s_.size() && s_[pos_] >= '0' && s_[pos_] <= '9') { pos_++; digits = true; }
        }
        if (digits && pos_ < s_.size() && (s_[pos_] == 'e' || s_[pos_] == 'E')) {
            size_t save = pos_;
            pos_++;
            if (pos_ < s_.size() && (s_[pos_] == '+' || s_[pos_] == '-')) pos_++;
            bool expDigits = false;
            while (pos_ < s_.size() && s_[pos_] >= '0' && s_[pos_] <= '9') { pos_++; expDigits = true; }
            if (!expDigits) pos_ = save;
        }
        if (!digits) return false;
        std::string numStr = s_.substr(start, pos_ - start);
        out.type = Value::Number;
        out.numVal = strtod(numStr.c_str(), nullptr);
        return true;
    }

    bool parseValue(Value& out, int depth) {
        if (depth > 64) return false;
        skipWs();
        if (pos_ >= s_.size()) return false;
        char c = s_[pos_];
        if (c == '{') {
            pos_++;
            out.type = Value::Object;
            out.obj.clear();
            skipWs();
            if (pos_ < s_.size() && s_[pos_] == '}') { pos_++; return true; }
            while (true) {
                skipWs();
                std::string key;
                if (!parseString(key)) return false;
                skipWs();
                if (pos_ >= s_.size() || s_[pos_] != ':') return false;
                pos_++;
                Value v;
                if (!parseValue(v, depth + 1)) return false;
                out.obj.emplace_back(std::move(key), std::move(v));
                skipWs();
                if (pos_ >= s_.size()) return false;
                if (s_[pos_] == ',') { pos_++; continue; }
                if (s_[pos_] == '}') { pos_++; return true; }
                return false;
            }
        }
        if (c == '[') {
            pos_++;
            out.type = Value::Array;
            out.arr.clear();
            skipWs();
            if (pos_ < s_.size() && s_[pos_] == ']') { pos_++; return true; }
            while (true) {
                Value v;
                if (!parseValue(v, depth + 1)) return false;
                out.arr.push_back(std::move(v));
                skipWs();
                if (pos_ >= s_.size()) return false;
                if (s_[pos_] == ',') { pos_++; continue; }
                if (s_[pos_] == ']') { pos_++; return true; }
                return false;
            }
        }
        if (c == '"') {
            out.type = Value::String;
            return parseString(out.strVal);
        }
        if (c == 't' && s_.compare(pos_, 4, "true") == 0) {
            pos_ += 4;
            out.type = Value::Bool;
            out.boolVal = true;
            return true;
        }
        if (c == 'f' && s_.compare(pos_, 5, "false") == 0) {
            pos_ += 5;
            out.type = Value::Bool;
            out.boolVal = false;
            return true;
        }
        if (c == 'n' && s_.compare(pos_, 4, "null") == 0) {
            pos_ += 4;
            out.type = Value::Null;
            return true;
        }
        if (c == '-' || c == '+' || (c >= '0' && c <= '9')) {
            return parseNumber(out);
        }
        return false;
    }
};

} // namespace

bool parse(const std::string& text, Value& out, std::string* err) {
    Parser p(text);
    out = Value();
    if (!p.parseAll(out)) {
        if (err) *err = "JSON 解析失败";
        return false;
    }
    return true;
}

} // namespace json
