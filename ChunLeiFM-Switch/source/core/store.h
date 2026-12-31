#pragma once

#include <string>
#include <vector>
#include "stations.h"

namespace core {

struct AppState {
    std::string theme = "ink";
    int volume = 75;

    std::vector<Station> favorites;
    std::vector<Station> recents;
    std::vector<Station> custom;

    bool load();
    bool save() const;

    bool isFavorite(const std::string& id) const;
    void addFavorite(const Station& st);
    void removeFavorite(const std::string& id);
    void toggleFavorite(const Station& st);
    void pushRecent(const Station& st);
    bool addCustom(const Station& st);
    void removeCustom(const std::string& id);
};

} // namespace core
