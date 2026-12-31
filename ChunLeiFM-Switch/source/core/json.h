#pragma once

#include <string>
#include <vector>
#include <utility>
#include <cstddef>

namespace json {

struct Value {
    enum Type { Null, Bool, Number, String, Array, Object } type = Null;

    bool boolVal = false;
    double numVal = 0;
    std::string strVal;
    std::vector<Value> arr;
    std::vector<std::pair<std::string, Value>> obj;

    bool isNull() const { return type == Null; }
    bool isBool() const { return type == Bool; }
    bool isNumber() const { return type == Number; }
    bool isString() const { return type == String; }
    bool isArray() const { return type == Array; }
    bool isObject() const { return type == Object; }

    size_t size() const { return type == Array ? arr.size() : (type == Object ? obj.size() : 0); }

    // 对象/数组访问
    const Value* find(const std::string& key) const;
    const Value* at(size_t i) const;

    // 对象字段取值（非对象或无字段返回默认值）
    std::string str(const std::string& key, const std::string& def = "") const;
    double num(const std::string& key, double def = 0) const;
    long long integer(const std::string& key, long long def = 0) const;
    bool flag(const std::string& key, bool def = false) const;
    const Value* field(const std::string& key) const { return find(key); }

    // 自身取值
    std::string asString(const std::string& def = "") const;
    double asNumber(double def = 0) const;
    long long asInt(long long def = 0) const;
    bool asBool(bool def = false) const;

    // 构造
    static Value makeNull();
    static Value makeBool(bool b);
    static Value makeNumber(double n);
    static Value makeString(const std::string& s);
    static Value makeArray();
    static Value makeObject();
    void set(const std::string& key, Value v);
    void push(Value v);

    std::string dump() const;
};

bool parse(const std::string& text, Value& out, std::string* err = nullptr);

} // namespace json
