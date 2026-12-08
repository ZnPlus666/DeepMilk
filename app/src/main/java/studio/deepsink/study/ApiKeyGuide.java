package studio.deepsink.study;

final class ApiKeyGuide {
    static final String KEY_PORTAL = "https://platform.deepseek.com/api_keys";
    private static final String INTRO = "先配置 DeepSeek API Key，就可以开始联网对话。";
    static final String REGENERATED_INTRO = "用三步设置 DeepSeek API Key。";

    static boolean isKeyGuide(String text) {
        return text.startsWith(INTRO) || text.startsWith(REGENERATED_INTRO) || text.startsWith(AppLanguage.englishText(INTRO)) || text.startsWith(AppLanguage.englishText(REGENERATED_INTRO));
    }

    static String keyGuide(boolean alternative) {
        if (alternative) {
            return AppLanguage.text(REGENERATED_INTRO) + AppLanguage.text("\n\n" + """
                    - **创建**：打开回复下方的「打开 DeepSeek API Keys」，登录开放平台并创建一个 Key，复制完整密钥。
                    - **保存**：点应用左上角菜单，点侧栏底部的账号行，进入「调用管理 → API Key」。粘贴并点「保存」。API 接口保留默认值 https://api.deepseek.com。
                    - **试发**：回到对话，发送一条纯文字消息。如果提示 Key 无效或余额不足，回开放平台检查密钥状态或 API 余额。
                    """);
        }
        return AppLanguage.text(INTRO) + AppLanguage.text("\n\n" + """
                ## 1. 获取 API Key
                - 点回复下方的「打开 DeepSeek API Keys」，登录 DeepSeek 开放平台。
                - 在 API Keys 页面创建新密钥，复制显示的完整 Key。

                ## 2. 填入应用
                - 点左上角菜单，再点侧栏底部的账号行打开设置。
                - 进入「调用管理 → API Key」，粘贴密钥并点「保存」。API 接口保留默认值 https://api.deepseek.com。

                ## 3. 发送第一条消息
                - 返回对话，发送一句纯文字，例如「用一句话介绍你自己」。
                - 如果提示 Key 无效，检查密钥是否完整、是否仍有效。如果提示余额不足，到开放平台检查 API 余额。
                """);
    }

    private ApiKeyGuide() {}
}
