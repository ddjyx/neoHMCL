# neoHMCL 官网

使用 Python 3.11 或更新版本，从仓库根目录构建。构建会读取 GitHub 最新正式版，下载四个发行文件并核对 SHA-256，最后生成独立的静态站点。

```sh
python site/build.py
python -m http.server 8765 --bind 127.0.0.1 --directory site/dist
```

预览地址为 `http://127.0.0.1:8765`。

## 部署到 Cloudflare Pages

当前官网为 [neohmcl.pages.dev](https://neohmcl.pages.dev/)，使用 Pages 直接上传。维护者可以从仓库根目录运行以下命令更新生产站点。

```sh
python site/build.py
npx wrangler@4 pages deploy site/dist --project-name neohmcl --branch main
```

## 新建站点

在 Cloudflare 控制台的 **Workers 和 Pages → 创建应用 → Pages** 中选择一种方式。

- **直接上传**。上传 `site/dist` 文件夹，或上传以 `index.html` 为根文件的 ZIP 包，点击部署。以后发版时重新构建并上传到同一项目。
- **连接 GitHub**。选择 `ddjyx/neoHMCL`，生产分支选包含官网代码的 `main`，框架预设选 `None`，构建命令填 `python3 site/build.py`，输出目录填 `site/dist`，根目录保持默认。合并官网代码后再执行首次构建。

对于连接 GitHub 的项目，可在 Pages 的构建设置里为生产分支创建 Deploy Hook，并将 URL 保存为 GitHub 仓库的 Actions secret `PAGES_DEPLOY_HOOK`。发布流程创建正式 Release 后会触发一次构建，使官网使用刚发布的文件。直接上传的项目通过再次上传更新。
