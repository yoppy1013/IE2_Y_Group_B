package jp.ac.shibaura_it.clientmanagement.databaseserver;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * サーバのメモリに保存する {@link Database}（cm.storage=memory）。
 * VPN につながずに動かすときやテストで使う。サーバを止めると消える。
 */
public class MemoryDatabase implements Database {

    private final Map<String, UserData> accounts = new HashMap<>();
    private final Map<String, List<ResultData>> matchResults = new HashMap<>();

    @Override
    public synchronized UserData findAccount(String userName) {
        return userName == null ? null : accounts.get(userName);
    }

    @Override
    public synchronized boolean saveAccount(String userName, String password) {
        if (userName == null || password == null || accounts.containsKey(userName)) {
            return false;
        }
        accounts.put(userName, UserData.createHashed(userName, password));
        return true;
    }

    @Override
    public synchronized List<ResultData> findMatchResults(String userName) {
        List<ResultData> results = userName == null ? null : matchResults.get(userName);
        return results == null ? List.of() : List.copyOf(results);
    }

    @Override
    public synchronized boolean saveMatchResults(List<ResultData> results) {
        if (results == null || results.isEmpty()
                || results.stream().anyMatch(r -> r == null || r.getUserName() == null
                        || !accounts.containsKey(r.getUserName()))) {
            return false;
        }
        for (ResultData result : results) {
            matchResults.computeIfAbsent(result.getUserName(), key -> new ArrayList<>()).add(result);
        }
        return true;
    }
}
