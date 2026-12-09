const en = {
  pages: "Pages",
  back: "All pages",
  add: "New page",
  edit: "Edit",
  title: "Title",
  text: "Text",
  save: "Save",
  cancel: "Cancel",
  empty: "Nothing here yet. Write the first page.",
  email: "Email",
  password: "Password",
  signIn: "Sign in",
  signUp: "Create an account",
  failed: "That did not work. Try again.",
};

const zh: typeof en = {
  pages: "文档",
  back: "全部文档",
  add: "新建",
  edit: "修改",
  title: "标题",
  text: "正文",
  save: "保存",
  cancel: "取消",
  empty: "还没有文档，来写第一篇。",
  email: "邮箱",
  password: "密码",
  signIn: "登录",
  signUp: "注册账号",
  failed: "没成功，再试一次。",
};

export type Words = typeof en;
export const WORDS = { en, zh };
export const lang = navigator.language.startsWith("zh") ? "zh" : "en";
