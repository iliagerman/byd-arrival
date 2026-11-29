package local.byd.arrival;

final class Vault {
    Vault(android.content.Context context) {}
    org.json.JSONObject load() throws Exception {
        return new org.json.JSONObject().put("username",ArrivalFlowTest.USER).put("password",ArrivalFlowTest.PASS).put("pin","123456");
    }
}
