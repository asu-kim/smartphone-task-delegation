import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.JSONArray;
import org.json.JSONObject;

public class DraftRead {
    public static void main(String[] args) throws Exception {
        // run-as selects the broker UID. Only rows belonging to the supplied synthetic task are output.
        try (SQLiteDatabase db = SQLiteDatabase.openDatabase("databases/approvals.db",null,SQLiteDatabase.OPEN_READONLY)) {
            JSONObject evidence = new JSONObject();
            try (Cursor c = db.rawQuery("SELECT COUNT(*) FROM drafts",null)) {
                c.moveToFirst(); evidence.put("total",c.getInt(0));
            }
            JSONArray drafts = new JSONArray();
            try (Cursor c = db.rawQuery("SELECT email,instant FROM drafts WHERE task=?",new String[]{args[0]})) {
                while(c.moveToNext()) drafts.put(new JSONObject().put("email",c.getString(0)).put("instant",c.getString(1)));
            }
            System.out.println(evidence.put("drafts",drafts).toString());
        }
    }
}
