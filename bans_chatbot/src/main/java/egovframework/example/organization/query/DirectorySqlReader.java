package egovframework.example.organization.query;

import egovframework.example.auth.domain.SessionActor;
import java.util.*;

public interface DirectorySqlReader {
    Rows read(SessionActor actor, DirectorySqlQuery query);
    record Rows(List<Map<String, String>> items, boolean truncated) {
        public Rows { items = items.stream().map(Map::copyOf).toList(); }
        @Override public String toString() { return "DirectorySqlRows[count=" + items.size() + "]"; }
    }
}
