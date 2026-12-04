package com.luogen.filehub.data

/**
 * 代码语言的第二轮扩充：安卓 / Windows / Linux(Debian·Ubuntu·CentOS·RedHat) / 苹果(macOS·iOS)
 * 以及工程界常见的各种源码、脚本、构建、配置格式。
 *
 * 分开放的原因：CodeLang 那份是通用语言，这一份按平台归类，方便以后继续往上加；
 * 识别和预览走的是同一套（CodeLang.of 会在这里兜底），所以加进来就等于「能认、能高亮、能看」。
 */
object CodeLangMore {

    private fun kw(s: String): Set<String> =
        s.split(' ', '\n', '\t').filter { it.isNotBlank() }.toSet()

    private val C_BASE = kw(
        """
        if else for while do switch case default break continue return goto sizeof typedef struct union enum
        static const extern inline volatile register auto signed unsigned void class public private protected
        virtual override final abstract interface extends implements import package namespace using template
        new delete this super try catch finally throw true false null nullptr var val fun let fn def function
        """.trimIndent()
    )

    private val SH_BASE = kw(
        """
        if then else elif fi for do done while until case esac function return local export declare readonly
        set unset shift source alias in select time break continue echo printf read eval exec exit trap
        """.trimIndent()
    )

    val LANGS: List<CodeLang.Lang> = listOf(

        // ---------- 安卓 / Java 生态 ----------
        CodeLang.Lang(
            "Android XML", setOf("xml", "xsd", "xsl", "xslt", "svg", "plist", "storyboard", "xib", "resx",
                "csproj", "vcxproj", "fsproj", "vbproj", "proj", "props", "targets", "nuspec", "manifest",
                "xaml", "axml", "jmx", "pom", "xsd2", "wsdl", "iml", "launch", "xcscheme", "entitlements",
                "storyboardc", "stringsdict", "fxml", "qrc", "ui"),
            listOf(), "<!--" to "-->",
            kw("xml version encoding standalone android tools app xmlns layout width height id text src style theme name value parent"),
            emptySet()
        ),
        CodeLang.Lang(
            "AIDL", setOf("aidl"),
            listOf("//"), "/*" to "*/",
            kw("package import interface parcelable oneway in out inout void"),
            kw("int long boolean float double String byte char List Map")
        ),
        CodeLang.Lang(
            "Smali", setOf("smali", "smi"),
            listOf("#"), null,
            kw(".class .super .implements .field .method .end method .registers .locals .param .annotation .line .prologue .local .catch .array-data .packed-switch .sparse-switch invoke virtual direct static super interface new instance of move result return const goto if eq ne lt gt le ge and or xor shl shr ushr add sub mul div rem neg not int long float double object string class type field"),
            emptySet()
        ),
        CodeLang.Lang(
            "ProGuard 规则", setOf("pro", "proguard", "rules2"),
            listOf("#"), null,
            kw("-keep -keepclassmembers -keepclasseswithmembers -dontwarn -dontoptimize -dontobfuscate -dontshrink -keepattributes -keepnames -allowaccessmodification -repackageclasses -flattenpackagehierarchy -optimizationpasses -target -injars -outjars -libraryjars -adaptclassstrings"),
            emptySet()
        ),
        CodeLang.Lang(
            "Gradle 构建脚本", setOf("gradle", "gradle2", "kts"),
            listOf("//"), "/*" to "*/",
            kw("android dependencies plugins buildscript repositories compileSdk minSdk targetSdk versionCode versionName applicationId implementation api testImplementation debugImplementation release debug signingConfigs buildTypes defaultConfig flavorDimensions productFlavors sourceSets lintOptions packagingOptions kotlin jvmTarget namespace compileOptions viewBinding dataBinding compose true false by ext project task apply from"),
            emptySet()
        ),
        CodeLang.Lang(
            "Java 属性文件", setOf("properties", "prop", "props", "buildprop"),
            listOf("#", "!"), null,
            emptySet(), emptySet()
        ),

        // ---------- Windows ----------
        CodeLang.Lang(
            "Windows 注册表", setOf("reg"),
            listOf(";"), null,
            kw("Windows Registry Editor Version REGEDIT4 HKEY_CLASSES_ROOT HKEY_CURRENT_USER HKEY_LOCAL_MACHINE HKEY_USERS HKEY_CURRENT_CONFIG dword hex"),
            emptySet()
        ),
        CodeLang.Lang(
            "INF 驱动信息", setOf("inf"),
            listOf(";"), null,
            kw("Version Signature Class ClassGuid Provider DriverVer CatalogFile DefaultInstall DefaultUninstall AddService AddReg CopyFiles DestinationDirs ServiceType Start DisplayName SourceDisksFiles SourceDisksNames Manufacturer Models Sections"),
            emptySet()
        ),
        CodeLang.Lang(
            "NSIS 安装脚本", setOf("nsi", "nsh"),
            listOf(";", "#"), "/*" to "*/",
            kw("Name OutFile InstallDir InstallDirRegKey RequestExecutionLevel SetCompressor Page PageEx Section SectionEnd SectionGroup Function FunctionEnd Macro MacroEnd Var StrCpy StrCmp IfErrors File SetOutPath WriteRegStr DeleteRegKey WriteUninstaller ExecShell MessageBox DetailPrint"),
            emptySet()
        ),
        CodeLang.Lang(
            "Inno Setup 脚本", setOf("iss", "isl"),
            listOf(";"), null,
            kw("AppName AppVersion AppPublisher DefaultDirName DefaultGroupName OutputDir OutputBaseFilename Compression SolidCompression SetupIconFile UninstallDisplayIcon PrivilegesRequired ArchitecturesInstallIn64BitMode Files DirFlags Types Tasks Icons Run Registry Code"),
            emptySet()
        ),
        CodeLang.Lang(
            "WiX 安装描述", setOf("wxs", "wxi"),
            listOf(), "<!--" to "-->",
            kw("Product Package Directory File Component Feature Installer WiX Property RegistryValue Shortcut"),
            emptySet()
        ),
        CodeLang.Lang(
            "Windows 资源脚本", setOf("rc", "rc2", "rh"),
            listOf("//"), "/*" to "*/",
            kw("IDD_DIALOG DIALOG DIALOGEX MENU POPUP MENUITEM STRINGTABLE ICON BITMAP VERSIONINFO BEGIN END CAPTION STYLE EXSTYLE FONT TEXT CTEXT LTEXT RTEXT EDITTEXT PUSHBUTTON DEFPUSHBUTTON GROUPBOX LISTBOX COMBOBOX CONTROL"),
            emptySet()
        ),
        CodeLang.Lang(
            "HLSL 着色器", setOf("hlsl", "fx", "fxh", "cg", "cginc"),
            listOf("//"), "/*" to "*/",
            kw("cbuffer register sampler sampler2D samplerCube Texture2D Texture3D TextureCube float float2 float3 float4 half int uint bool matrix struct return if else for while technique pass vertexshader pixelshader SV_POSITION SV_TARGET"),
            emptySet()
        ),
        CodeLang.Lang(
            "MSBuild 项目", setOf("msbuild", "props2", "targets2"),
            listOf(), "<!--" to "-->",
            kw("Project Target PropertyGroup ItemGroup Reference Compile Include Exclude Condition Configuration Platform ToolsVersion DefaultTargets"),
            emptySet()
        ),
        CodeLang.Lang(
            "IDL 接口描述", setOf("idl", "odl"),
            listOf("//"), "/*" to "*/",
            kw("import interface module library coclass uuid version in out inout retval pointer_default helpstring propget propput"),
            emptySet()
        ),
        CodeLang.Lang(
            "AutoIt 脚本", setOf("au3"),
            listOf(";"), "#cs" to "#ce",
            kw("Func EndFunc If Then Else ElseIf EndIf For To Next While WEnd Select Case EndSelect Local Global Dim Const Return ExitLoop ContinueLoop MsgBox Run ShellExecute Send WinWait Sleep FileOpen FileRead FileWrite"),
            emptySet()
        ),
        CodeLang.Lang(
            "Nushell 脚本", setOf("nu", "nuon"),
            listOf("#"), null,
            kw("let mut def export use module if else for in match return do echo each where select get"),
            emptySet()
        ),

        // ---------- Linux：构建 / 打包 / 系统 ----------
        CodeLang.Lang(
            "Makefile 构建", setOf("mk", "mak", "kbuild", "am", "ac", "m4", "in"),
            listOf("#"), null,
            kw("ifeq ifneq ifdef ifndef else endif define endef include export unexport override PHONY all clean install prefix CC CXX CFLAGS LDFLAGS LDLIBS OBJS SRCS TARGET"),
            emptySet()
        ),
        CodeLang.Lang(
            "CMake", setOf("cmake", "cmake2"),
            listOf("#"), null,
            kw("cmake_minimum_required project add_executable add_library add_subdirectory target_link_libraries target_include_directories set unset if elseif else endif foreach endforeach function endfunction macro endmacro find_package include install option message configure_file"),
            emptySet()
        ),
        CodeLang.Lang(
            "Kconfig", setOf("kconfig"),
            listOf("#"), null,
            kw("config menuconfig menu endmenu depends on select default bool tristate string int hex help source if endif choice endchoice prompt range visible"),
            emptySet()
        ),
        CodeLang.Lang(
            "设备树 DTS", setOf("dts", "dtsi", "dtso"),
            listOf("//"), "/*" to "*/",
            kw("compatible model reg interrupt parent address cells size cells status linux phandle gpio pinctrl clocks clock names dma ranges include"),
            emptySet()
        ),
        CodeLang.Lang(
            "链接脚本 LD", setOf("ld", "lds", "ldscript", "map2", "x"),
            listOf("/*"), "/*" to "*/",
            kw("MEMORY SECTIONS ENTRY OUTPUT_FORMAT OUTPUT_ARCH PROVIDE KEEP ALIGN AT SUBALIGN ORIGIN LENGTH"),
            emptySet()
        ),
        CodeLang.Lang(
            "RPM Spec", setOf("spec", "rpmspec"),
            listOf("#"), null,
            kw("Name Version Release Summary License URL Source Group BuildRequires Requires Provides Obsoletes Conflicts %description %prep %build %install %files %changelog %post %pre %preun %postun %defattr %attr %config %doc %dir %if %else %endif %define %global %setup %patch"),
            emptySet()
        ),
        CodeLang.Lang(
            "Kickstart 安装脚本", setOf("ks", "kickstart"),
            listOf("#"), null,
            kw("install cdrom url harddrive nfs lang keyboard timezone rootpw auth firewall selinux network user group bootloader partition logvol volgroup raid zerombr clearpart reboot skipx text graphical poweroff halt firstboot %packages %pre %post %end @core"),
            emptySet()
        ),
        CodeLang.Lang(
            "SELinux 策略", setOf("te", "if2", "fc2"),
            listOf("#"), null,
            kw("policy_module require type typealias attribute role allow neverallow dontaudit auditallow gen_context macro module interface"),
            emptySet()
        ),
        CodeLang.Lang(
            "Gentoo Ebuild", setOf("ebuild", "eclass"),
            listOf("#"), null,
            kw("EAPI DESCRIPTION HOMEPAGE SRC_URI LICENSE SLOT KEYWORDS IUSE DEPEND RDEPEND BDEPEND inherit src_prepare src_compile src_install src_unpack newbin dobin dodoc einstall emerge"),
            emptySet()
        ),
        CodeLang.Lang(
            "Arch PKGBUILD", setOf("pkgbuild", "install2"),
            listOf("#"), null,
            kw("pkgname pkgver pkgrel epoch pkgdesc arch url license depends makedepends source sha256sums prepare build check package"),
            emptySet()
        ),
        CodeLang.Lang(
            "Debian 打包脚本", setOf("debian", "control2", "dsc", "changes"),
            listOf("#"), null,
            kw("Source Package Binary Version Priority Section Maintainer Uploaders Build-Depends Standards-Version Homepage Vcs Package-Type Format Files Checksums-Sha256"),
            emptySet()
        ),
        CodeLang.Lang(
            "pkg-config", setOf("pc", "pc2"),
            listOf("#"), null,
            kw("prefix exec_prefix libdir includedir Name Description Version Requires Requires private Libs Libs private Cflags"),
            emptySet()
        ),
        CodeLang.Lang(
            "Meson 构建", setOf("meson", "build2"),
            listOf("#"), null,
            kw("project executable library dependency files subdir if else elif endif foreach endforeach foreach endforeach option import declare_dependency install_data install_headers"),
            emptySet()
        ),
        CodeLang.Lang(
            "Autotools 宏", setOf("ac2", "am2", "m4sh"),
            listOf("#", "dnl"), null,
            kw("AC_INIT AC_PROG_CC AC_PROG_CXX AM_INIT_AUTOMAKE AC_CONFIG_FILES AC_OUTPUT AC_DEFINE AC_SUBST AC_CHECK_LIB AC_CHECK_HEADERS"),
            emptySet()
        ),
        CodeLang.Lang(
            "systemd 单元", setOf("service", "socket", "timer", "mount", "target2", "slice", "path", "automount", "swap", "netdev", "network", "link"),
            listOf("#", ";"), null,
            kw("Unit Service Install Socket Timer ExecStart ExecStop ExecReload ExecStartPre ExecStartPost User Group WorkingDirectory Restart RestartSec Type Environment EnvironmentFile WantedBy RequiredBy Also ListenStream ListenDatagram OnCalendar"),
            emptySet()
        ),
        CodeLang.Lang(
            "udev 规则", setOf("rules", "rule"),
            listOf("#"), null,
            kw("ACTION SUBSYSTEM KERNEL NAME SYMLINK OWNER GROUP MODE ATTRS ATTR ENV PROGRAM RUN IMPORT LABEL UUID"),
            emptySet()
        ),
        CodeLang.Lang(
            "桌面快捷方式", setOf("desktop"),
            listOf("#"), null,
            kw("Desktop Entry Name Name Comment Exec Icon Type Terminal Categories MimeType Version StartupNotify"),
            emptySet()
        ),

        // ---------- 苹果 ----------
        CodeLang.Lang(
            "Xcode 工程文件", setOf("pbxproj", "xcodeproj2", "xcworkspacedata"),
            listOf("//"), "/*" to "*/",
            kw("isa PBXBuildFile PBXFileReference PBXGroup PBXNativeTarget PBXProject PBXSourcesBuildPhase XCBuildConfiguration XCConfigurationList PRODUCT_NAME PRODUCT_BUNDLE_IDENTIFIER IPHONEOS_DEPLOYMENT_TARGET SWIFT_VERSION CODE_SIGN_STYLE rootObject buildSettings"),
            emptySet()
        ),
        CodeLang.Lang(
            "Xcode 配置", setOf("xcconfig", "xcscheme", "xcsettings", "pbxuser"),
            listOf("//"), null,
            kw("PRODUCT_NAME PRODUCT_BUNDLE_IDENTIFIER CODE_SIGN_IDENTITY DEVELOPMENT_TEAM SWIFT_VERSION IPHONEOS_DEPLOYMENT_TARGET SDKROOT ARCHS VALID_ARCHS OTHER_LDFLAGS HEADER_SEARCH_PATHS"),
            emptySet()
        ),
        CodeLang.Lang(
            "Apple Strings", setOf("strings", "stringsdict"),
            listOf("//"), "/*" to "*/",
            kw("NSStringLocalizedFormatKey NSStringFormatSpecTypeKey NSStringFormatValueTypeKey"),
            emptySet()
        ),
        CodeLang.Lang(
            "Objective-C 头", setOf("pch", "objc", "objc2"),
            listOf("//"), "/*" to "*/",
            kw("@interface @implementation @end @property @synthesize @protocol @class @selector @synchronized #import #include #define #ifdef #ifndef #endif @try @catch @finally @autoreleasepool @available"),
            emptySet()
        ),

        // ---------- 其它语言 / 格式 ----------
        CodeLang.Lang(
            "F#", setOf("fs", "fsi", "fsx2", "fsscript"),
            listOf("//"), "(*" to "*)",
            kw("let mutable module namespace open type match with function fun if then else elif for to downto while do yield return async use in rec and begin end exception class interface member override static"),
            emptySet()
        ),
        CodeLang.Lang(
            "OCaml", setOf("ml", "mli", "mly", "mll"),
            listOf("//"), "(*" to "*)",
            kw("let rec in match with function fun type module struct sig end open include val mutable and if then else for to downto while do done begin exception raise try"),
            emptySet()
        ),
        CodeLang.Lang(
            "Standard ML", setOf("sml", "sig2", "fun2"),
            listOf("(*"), "(*" to "*)",
            kw("fun val type datatype structure signature end let in if then else case of and open local"),
            emptySet()
        ),
        CodeLang.Lang(
            "D 语言", setOf("d", "di"),
            listOf("//"), "/*" to "*/",
            C_BASE, emptySet()
        ),
        CodeLang.Lang(
            "Odin", setOf("odin"),
            listOf("//"), "/*" to "*/",
            kw("package import proc struct enum union if for switch case return defer using foreign cast transmute distinct bit_set run"),
            emptySet()
        ),
        CodeLang.Lang(
            "V 语言", setOf("vsh", "vv"),
            listOf("//"), "/*" to "*/",
            kw("module import fn struct enum union mut pub const if else for in match return none orm"),
            emptySet()
        ),
        CodeLang.Lang(
            "Ballerina", setOf("bal"),
            listOf("//"), null,
            kw("import public function service resource remote worker type record object if else foreach while return check panic"),
            emptySet()
        ),
        CodeLang.Lang(
            "ABAP", setOf("abap"),
            listOf("*", "\""), null,
            kw("REPORT PROGRAM DATA TYPE TABLES SELECT FROM WHERE INTO ENDSELECT IF ELSEIF ELSE ENDIF LOOP ENDLOOP CALL FUNCTION ENDFUNCTION FORM ENDFORM PERFORM CLASS ENDCLASS METHOD ENDMETHOD TRY CATCH ENDTRY"),
            emptySet()
        ),
        CodeLang.Lang(
            "COBOL", setOf("cob", "cbl", "cpy", "cobol"),
            listOf("*"), null,
            kw("IDENTIFICATION DIVISION PROGRAM-ID ENVIRONMENT DATA WORKING-STORAGE PROCEDURE SECTION MOVE TO PERFORM DISPLAY ACCEPT IF ELSE END-IF COMPUTE STOP RUN PIC VALUE"),
            emptySet()
        ),
        CodeLang.Lang(
            "Ada", setOf("ada", "adb", "ads"),
            listOf("--"), null,
            kw("with use procedure function package begin end is if then else elsif loop while for in out return declare exception raise type subtype record array constant"),
            emptySet()
        ),
        CodeLang.Lang(
            "WebAssembly 文本", setOf("wat", "wast"),
            listOf(";;"), "(;" to ";)",
            kw("module func param result local global memory table data elem export import call block loop if then else end br br_if return i32 i64 f32 f64"),
            emptySet()
        ),
        CodeLang.Lang(
            "LLVM IR", setOf("ll"),
            listOf(";"), null,
            kw("define declare target triple datalayout attributes global constant module align load store call ret br switch phi alloca getelementptr i8 i16 i32 i64 float double void ptr label"),
            emptySet()
        ),
        CodeLang.Lang(
            "CUDA", setOf("cu", "cuh"),
            listOf("//"), "/*" to "*/",
            kw("__global__ __device__ __host__ __shared__ __constant__ __managed__ blockIdx threadIdx blockDim gridDim syncthreads cudaMalloc cudaMemcpy cudaFree kernel launch"),
            emptySet()
        ),
        CodeLang.Lang(
            "OpenCL", setOf("cl", "clh"),
            listOf("//"), "/*" to "*/",
            kw("__kernel __global __local __constant __private get_global_id get_local_id get_group_id barrier local global constant"),
            emptySet()
        ),
        CodeLang.Lang(
            "OpenGL 着色器", setOf("glslv", "glslf", "geom", "tesc", "tese", "comp"),
            listOf("//"), "/*" to "*/",
            kw("attribute uniform varying in out layout version precision highp mediump lowp void main gl_Position gl_FragColor sampler2D vec2 vec3 vec4 mat4"),
            emptySet()
        ),
        CodeLang.Lang(
            "Thrift", setOf("thrift"),
            listOf("//"), "/*" to "*/",
            kw("namespace include struct enum union service exception typedef required optional oneway extends throws"),
            emptySet()
        ),
        CodeLang.Lang(
            "Cap'n Proto", setOf("capnp"),
            listOf("#"), null,
            kw("struct enum interface union const annotation import using extend"),
            emptySet()
        ),
        CodeLang.Lang(
            "FlatBuffers", setOf("fbs"),
            listOf("//"), "/*" to "*/",
            kw("namespace include attribute table struct enum union r_required root_type"),
            emptySet()
        ),
        CodeLang.Lang(
            "Avro IDL", setOf("avdl", "avpr", "avsc2"),
            listOf("//"), "/*" to "*/",
            kw("protocol record enum error fixed import java annotation"),
            emptySet()
        ),
        CodeLang.Lang(
            "CUE", setOf("cue"),
            listOf("//"), null,
            kw("package import let if for in close struct string int float bool list bottom"),
            emptySet()
        ),
        CodeLang.Lang(
            "Rego 策略", setOf("rego"),
            listOf("#"), null,
            kw("package import default allow deny input data rule some every not with as if else"),
            emptySet()
        ),
        CodeLang.Lang(
            "Bicep", setOf("bicep"),
            listOf("//"), "/*" to "*/",
            kw("param var resource module output targetScope if for in existing"),
            emptySet()
        ),
        CodeLang.Lang(
            "Jinja 模板", setOf("jinja", "jinja2", "j2", "njk", "swig"),
            listOf("{#"), "{#" to "#}",
            kw("if else elif endif for endfor in block endblock extends include import from set endset with endwith macro endmacro call endcall filter endfilter raw endraw"),
            emptySet()
        ),
        CodeLang.Lang(
            "Mustache 模板", setOf("mustache", "hbs2", "handlebars"),
            listOf(), "{{!" to "}}",
            kw("if unless each with lookup log else"),
            emptySet()
        ),
        CodeLang.Lang(
            "EJS 模板", setOf("ejs"),
            listOf(), "<%" to "%>",
            kw("if else for while include partial layout"),
            emptySet()
        ),
        CodeLang.Lang(
            "Pug 模板", setOf("pug", "jade"),
            listOf("//"), null,
            kw("if else each for while mixin include extends block"),
            emptySet()
        ),
        CodeLang.Lang(
            "Liquid 模板", setOf("liquid"),
            listOf(), "{%" to "%}",
            kw("if elsif else endif for endfor in assign capture endcapture include render section layout case when endcase"),
            emptySet()
        ),
        CodeLang.Lang(
            "Razor 页面", setOf("cshtml", "vbhtml", "razor"),
            listOf("//"), "@*" to "*@",
            kw("@model @using @if @else @foreach @for @while @section @RenderBody @Html @Url @ViewBag @ViewData"),
            emptySet()
        ),
        CodeLang.Lang(
            "Twig 模板", setOf("twig"),
            listOf("{#"), "{#" to "#}",
            kw("if elseif else endif for endfor in set block endblock extends include embed import from macro endmacro with endwith filter apply"),
            emptySet()
        ),
        CodeLang.Lang(
            "HEEx 模板", setOf("heex", "leex", "eex"),
            listOf("<%#"), "<%" to "%>",
            kw("if else for do end块 defmodule def render slot attr component live"),
            emptySet()
        ),
        CodeLang.Lang(
            "ERB 模板", setOf("erb", "rhtml"),
            listOf(), "<%" to "%>",
            kw("if else elsif end for while each do yield render content_for"),
            emptySet()
        ),
        CodeLang.Lang(
            "Vim 脚本", setOf("vim", "vimrc", "gvimrc", "nvim"),
            listOf("\""), null,
            kw("let set setlocal function endfunction if elseif else endif for endfor while endwhile return call command autocmd augroup endfunction map nmap imap vmap nnoremap inoremap"),
            emptySet()
        ),
        CodeLang.Lang(
            "Typst", setOf("typ"),
            listOf("//"), "/*" to "*/",
            kw("let set show import include if else for in while return #"),
            emptySet()
        ),
        CodeLang.Lang(
            "PlantUML", setOf("puml", "plantuml", "iuml", "pu"),
            listOf("'"), "/'" to "'/",
            kw("startuml enduml actor participant class interface component package namespace note as skinparam autonumber title legend"),
            emptySet()
        ),
        CodeLang.Lang(
            "Mermaid", setOf("mmd", "mermaid"),
            listOf("%%"), null,
            kw("graph flowchart sequenceDiagram classDiagram stateDiagram erDiagram gantt pie journey participant actor loop alt else opt end subgraph"),
            emptySet()
        ),
        CodeLang.Lang(
            "Graphviz DOT", setOf("dot", "gv", "graphviz"),
            listOf("//", "#"), "/*" to "*/",
            kw("digraph graph subgraph node edge strict rankdir label shape style color fontsize splines"),
            emptySet()
        ),
        CodeLang.Lang(
            "Nuget 包描述", setOf("nuspec2"),
            listOf(), "<!--" to "-->",
            kw("package id version authors description license dependencies"),
            emptySet()
        ),
        CodeLang.Lang(
            "Ninja 构建", setOf("ninja"),
            listOf("#"), null,
            kw("rule build default include subninja pool variable command description depfile deps"),
            emptySet()
        ),
        CodeLang.Lang(
            "Bazel BUILD", setOf("bzl", "bazel", "star", "bazelrc"),
            listOf("#"), null,
            kw("load rule cc_library cc_binary java_library android_binary aar_import glob srcs deps visibility name select"),
            emptySet()
        ),
        CodeLang.Lang(
            "Jenkins Pipeline", setOf("jenkinsfile", "groovy2"),
            listOf("//"), "/*" to "*/",
            kw("pipeline agent stages stage steps script sh echo node environment parameters post always success failure when withCredentials"),
            emptySet()
        ),
        CodeLang.Lang(
            "Terraform 配置", setOf("tf", "tfvars", "hcl2", "nomad2"),
            listOf("#", "//"), "/*" to "*/",
            kw("resource variable provider module data output locals terraform plan apply depends_on for_each count source version"),
            emptySet()
        ),
        CodeLang.Lang(
            "Protobuf", setOf("proto", "proto3", "protodevel"),
            listOf("//"), "/*" to "*/",
            kw("syntax package import option message enum service rpc returns repeated optional required oneof reserved extend map"),
            emptySet()
        ),
        CodeLang.Lang(
            "GraphQL", setOf("graphql", "gql", "graphqls", "graphqle"),
            listOf("#"), null,
            kw("query mutation subscription fragment type interface union enum input scalar schema extend implements directive"),
            emptySet()
        ),
        CodeLang.Lang(
            "Protocol 描述", setOf("http", "rest", "proto2"),
            listOf("#", "//"), null,
            kw("GET POST PUT PATCH DELETE HEAD OPTIONS HTTP/1.1 Authorization Content-Type Accept Host"),
            emptySet()
        ),
        CodeLang.Lang(
            "JSON Schema", setOf("schema", "schemajson"),
            listOf("//"), null,
            kw("type properties required items additionalProperties definitions ref enum minimum maximum pattern format"),
            emptySet()
        ),
        CodeLang.Lang(
            "Docker Compose", setOf("compose", "dockercompose"),
            listOf("#"), null,
            kw("version services image build ports volumes environment depends_on networks restart command"),
            emptySet()
        ),
        CodeLang.Lang(
            "Ansible 剧本", setOf("ansible", "playbook"),
            listOf("#"), null,
            kw("hosts become tasks name vars template copy service package user shell command notify handlers when loop with_items roles"),
            emptySet()
        ),
        CodeLang.Lang(
            "Starlark", setOf("starlark"),
            listOf("#"), null,
            kw("def return if else for in load fail print"),
            emptySet()
        ),
        CodeLang.Lang(
            "Rust 宏脚本", setOf("rlib"),
            listOf("//"), "/*" to "*/",
            C_BASE, emptySet()
        ),
        CodeLang.Lang(
            "Swift 接口", setOf("swiftinterface", "swiftdoc"),
            listOf("//"), "/*" to "*/",
            kw("import class struct enum protocol extension func var let init deinit public open internal private fileprivate static override mutating throws async await"),
            emptySet()
        ),
        CodeLang.Lang(
            "Kotlin 编译缓存", setOf("kotlin_module", "kotlin_metadata"),
            listOf("//"), null,
            kw("package class fun val var"),
            emptySet()
        ),
        CodeLang.Lang(
            "Lua 配置", setOf("luau", "rockspec2"),
            listOf("--"), "--[[" to "]]",
            kw("local function end if then else elseif for while do repeat until return require setmetatable"),
            emptySet()
        ),
        CodeLang.Lang(
            "Perl 模块", setOf("pm", "pl2", "t2", "pod"),
            listOf("#"), null,
            kw("package use strict warnings sub my our local if elsif else unless while foreach for return bless new require"),
            emptySet()
        ),
        CodeLang.Lang(
            "PHP 模板", setOf("tpl", "tpl2"),
            listOf("//", "#"), "/*" to "*/",
            kw("if else elseif endif foreach endforeach for endfor while endwhile include require echo print"),
            emptySet()
        ),
        CodeLang.Lang(
            "SQL 脚本", setOf("psql", "plsql", "pks", "pkb", "prc", "fnc", "trg", "hql", "cql"),
            listOf("--"), "/*" to "*/",
            kw("select insert update delete from where join inner left right outer group by order having limit offset create table view index procedure function trigger begin end declare if then else loop while return grant revoke commit rollback"),
            emptySet()
        ),
        CodeLang.Lang(
            "R 脚本", setOf("rprofile", "rscript"),
            listOf("#"), null,
            kw("function if else for while repeat return library require next break"),
            emptySet()
        ),
        CodeLang.Lang(
            "Stata 代码", setOf("do", "ado", "doh"),
            listOf("*"), "/*" to "*/",
            kw("use clear set sysuse gen generate replace drop keep sort by if else foreach forvalues while program end"),
            emptySet()
        ),
        CodeLang.Lang(
            "SAS 程序", setOf("sas"),
            listOf("*"), "/*" to "*/",
            kw("data set run by if then else do end input put proc means freq sort print format informat libname"),
            emptySet()
        ),
        CodeLang.Lang(
            "Mathematica", setOf("nb2", "wl", "m2"),
            listOf("(*"), "(*" to "*)",
            kw("Module Block If Which Switch Table Do While For Function With Set Delayed Print"),
            emptySet()
        ),
        CodeLang.Lang(
            "Modelica", setOf("mo", "mof"),
            listOf("//"), "/*" to "*/",
            kw("model equation algorithm end if then else for while when connect parameter input output Real Integer Boolean"),
            emptySet()
        ),
        CodeLang.Lang(
            "Quarto / Rmd", setOf("qmd", "rmarkdown"),
            listOf(), "<!--" to "-->",
            kw("title author format output execute echo warning message include fig width height"),
            emptySet()
        ),
        CodeLang.Lang(
            "Vue 组件", setOf("vue3", "vue2b"),
            listOf("//"), "<!--" to "-->",
            kw("template script setup export default components props data methods computed watch mounted"),
            emptySet()
        ),
        CodeLang.Lang(
            "Nushell 配置", setOf("nuconfig"),
            listOf("#"), null,
            kw("let mut def export use module"),
            emptySet()
        ),
        CodeLang.Lang(
            "Android 原生构建", setOf("androidmk"),
            listOf("#"), null,
            kw("LOCAL_PATH include CLEAR_VARS LOCAL_MODULE LOCAL_SRC_FILES LOCAL_C_INCLUDES LOCAL_SHARED_LIBRARIES LOCAL_STATIC_LIBRARIES BUILD_SHARED_LIBRARY BUILD_EXECUTABLE"),
            emptySet()
        ),
        CodeLang.Lang(
            "Firebase 规则", setOf("rulesjson", "firebaserules"),
            listOf("//"), null,
            kw("rules_version service match allow read write if request auth resource"),
            emptySet()
        ),
        CodeLang.Lang(
            "纯文本配置", setOf("list", "lst", "conf2", "config", "defaults", "presets", "params"),
            listOf("#", "//"), null,
            kw("true false on off yes no"),
            emptySet()
        ),
        CodeLang.Lang(
            "sed 脚本", setOf("sed"),
            listOf("#"), null,
            kw("s y p d P g G h H x b t T : a i c r R w W q Q l n N D"),
            emptySet()
        ),
        CodeLang.Lang(
            "Raku", setOf("raku", "rakumod", "rakudoc", "pm6"),
            listOf("#"), null,
            kw("my our has sub method class role module use need require given when default loop while for if else elsif unless say put print die return self"),
            emptySet()
        ),
        CodeLang.Lang(
            "Dhall", setOf("dhall"),
            listOf("--"), "{-" to "-}",
            kw("let in if then else merge toMap assert forall using missing Some None Natural Integer Double Text Bool List Optional Type Kind Sort"),
            emptySet()
        ),
        CodeLang.Lang(
            "Jsonnet", setOf("jsonnet", "libsonnet"),
            listOf("//", "#"), "/*" to "*/",
            kw("local function if then else for in import importstr importbin self super tailstrict assert error"),
            emptySet()
        ),
        CodeLang.Lang(
            "Hjson", setOf("hjson"),
            listOf("//", "#"), "/*" to "*/",
            kw("true false null"),
            emptySet()
        ),
        CodeLang.Lang(
            "G-code 数控程序", setOf("gcode", "nc", "tap", "ngc", "cnc"),
            listOf(";", "(", ")"), null,
            kw("G0 G1 G2 G3 G17 G18 G19 G20 G21 G28 G90 G91 M3 M4 M5 M8 M9 T S F X Y Z I J K R"),
            emptySet()
        ),
        CodeLang.Lang(
            "PLC 结构化文本", setOf("st", "scl"),
            listOf("//"), "(*" to "*)",
            kw("PROGRAM VAR VAR_INPUT VAR_OUTPUT VAR_IN_OUT END_VAR IF THEN ELSE ELSIF END_IF FOR TO BY DO END_FOR WHILE END_WHILE CASE OF END_CASE FUNCTION FUNCTION_BLOCK END_FUNCTION END_FUNCTION_BLOCK TRUE FALSE AND OR NOT"),
            kw("BOOL INT DINT REAL LREAL WORD DWORD TIME STRING")
        ),
        CodeLang.Lang(
            "TLA+", setOf("tla"),
            listOf("\\*"), "(*" to "*)",
            kw("MODULE EXTENDS VARIABLE VARIABLES CONSTANT CONSTANTS ASSUME THEOREM SPEC INIT NEXT ENABLED UNCHANGED LET IN IF THEN ELSE CASE CHOOSE SUBSET UNION DOMAIN EXCEPT"),
            emptySet()
        ),
        CodeLang.Lang(
            "SMT-LIB", setOf("smt2", "smt"),
            listOf(";"), null,
            kw("set-logic set-option declare-fun declare-const assert check-sat get-model push pop define-fun forall exists let"),
            kw("Int Real Bool BitVec Array String")
        ),
        CodeLang.Lang(
            "Lean", setOf("lean"),
            listOf("--"), "/-" to "-/",
            kw("theorem lemma def inductive structure class instance example by have show from fun let in if then else match with where import open namespace section end variable"),
            emptySet()
        ),
        CodeLang.Lang(
            "Agda", setOf("agda", "lagda"),
            listOf("--"), "{-" to "-}",
            kw("module open import data where let in record postulate field constructor mutual with rewrite"),
            emptySet()
        ),
        CodeLang.Lang(
            "Coq / Rocq", setOf("v2", "coq"),
            listOf("(*"), "(*" to "*)",
            kw("Theorem Lemma Definition Fixpoint Inductive Record Section End Import Require Proof Qed Admitted intros apply simpl rewrite destruct induction auto"),
            emptySet()
        ),
        CodeLang.Lang(
            "Isabelle", setOf("thy"),
            listOf("--", "(*"), "(*" to "*)",
            kw("theory imports begin end lemma theorem proof qed assumes shows fixes defines primrec fun datatype instantiation"),
            emptySet()
        ),
        CodeLang.Lang(
            "D2 图表", setOf("d2"),
            listOf("#"), null,
            kw("shape style direction vars classes steps near label icon width height link"),
            emptySet()
        ),
        CodeLang.Lang(
            "Just 构建", setOf("just", "justfile2"),
            listOf("#"), null,
            kw("set export alias import mod shebang just"),
            emptySet()
        )
    )

    /** 没有后缀、但一看到文件名就知道是什么的源码/构建/配置文件 */
    private val NAMED_PAIRS: List<Pair<List<String>, String>> = listOf(
        listOf("makefile", "gnumakefile", "bsdmakefile", "makefile.am", "makefile.in", "makefile.in2", "android.mk", "application.mk") to "Makefile 构建",
        listOf("cmakelists.txt") to "CMake",
        listOf("meson.build", "meson_options.txt", "meson.options") to "Meson 构建",
        listOf("kconfig", "kbuild") to "Kconfig",
        listOf("dockerfile", "containerfile", "dockerfile.dev", "dockerfile.prod") to "Dockerfile",
        listOf("jenkinsfile") to "Jenkins Pipeline",
        listOf("vagrantfile") to "Ruby",
        listOf("gemfile", "rakefile", "brewfile", "podfile", "fastfile", "guardfile", "capfile") to "Ruby",
        listOf("pkgbuild", "srcinfo") to "Arch PKGBUILD",
        listOf("build", "build.bazel", "workspace", "workspace.bazel", "module.bazel", ".bazelrc", "buck") to "Bazel BUILD",
        listOf(".gitignore", ".gitattributes", ".gitmodules", ".gitconfig", ".dockerignore", ".npmrc", ".yarnrc", ".babelrc", ".eslintrc", ".prettierrc", ".editorconfig", ".env", ".htaccess", ".clang-format", ".clang-tidy") to "纯文本配置",
        listOf("control", "rules", "changelog", "copyright", "compat", "watch", "source/format") to "Debian 打包脚本",
        listOf("go.mod", "go.sum") to "Go",
        listOf("cargo.toml", "cargo.lock") to "TOML",
        listOf("requirements.txt", "constraints.txt", "pipfile") to "纯文本配置",
        listOf("license", "licence", "copying", "notice", "authors", "readme", "readme.md", "readme.txt", "install", "todo", "version") to "纯文本配置",
        listOf("procfile", "heroku.yml") to "YAML",
        listOf("manifest.mf") to "Java 属性文件"
    )

    private val BY_EXT: Map<String, CodeLang.Lang> = run {
        val m = HashMap<String, CodeLang.Lang>()
        LANGS.forEach { l -> l.exts.forEach { e -> if (!m.containsKey(e)) m[e] = l } }
        m
    }

    private val BY_NAME: Map<String, CodeLang.Lang> = run {
        val m = HashMap<String, CodeLang.Lang>()
        NAMED_PAIRS.forEach { (names, langName) ->
            val lang = LANGS.firstOrNull { it.name == langName }
            if (lang != null) names.forEach { n -> m[n] = lang }
        }
        m
    }

    val EXT: Set<String> get() = BY_EXT.keys

    fun of(ext: String): CodeLang.Lang? = BY_EXT[ext.lowercase()]

    fun ofName(name: String): CodeLang.Lang? =
        BY_NAME[name.lowercase()] ?: of(name.substringAfterLast('.', ""))

    /** 是不是那种「没有后缀但肯定是源码」的文件名 */
    fun isSourceName(name: String): Boolean = BY_NAME.containsKey(name.lowercase())

    /** 带平台味道的类型标签（比统一叫「代码」更好认） */
    val LABELS: Map<String, String> = mapOf(
        // 安卓
        "aidl" to "安卓接口定义 · AIDL", "smali" to "安卓反编译源码 · Smali", "smi" to "安卓反编译源码 · Smali",
        "pro" to "代码 · ProGuard 规则", "proguard" to "代码 · ProGuard 规则",
        "axml" to "安卓二进制界面文件 · AXML", "manifest" to "安卓清单 · AndroidManifest",
        "gradle" to "安卓构建脚本 · Gradle", "kts" to "代码 · Kotlin 脚本",
        // Windows
        "reg" to "Windows 注册表脚本", "inf" to "Windows 驱动安装信息",
        "nsi" to "安装脚本 · NSIS", "nsh" to "安装脚本 · NSIS 头文件",
        "iss" to "安装脚本 · Inno Setup", "isl" to "安装脚本 · Inno Setup 片段",
        "wxs" to "安装描述 · WiX", "wxi" to "安装描述 · WiX 片段",
        "csproj" to "工程文件 · C# 项目", "vcxproj" to "工程文件 · C++ 项目",
        "fsproj" to "工程文件 · F# 项目", "vbproj" to "工程文件 · VB 项目",
        "sln" to "解决方案文件 · Visual Studio", "props" to "工程属性 · MSBuild",
        "targets" to "工程目标 · MSBuild", "rc" to "资源脚本 · Windows",
        "hlsl" to "着色器 · HLSL", "fx" to "着色器 · DirectX FX",
        "au3" to "脚本 · AutoIt",
        // Linux / Debian / RedHat
        "spec" to "打包描述 · RPM Spec", "ks" to "安装脚本 · Kickstart",
        "ebuild" to "打包脚本 · Gentoo Ebuild", "pkgbuild" to "打包脚本 · Arch PKGBUILD",
        "dsc" to "Debian 源码包描述", "changes" to "Debian 变更记录",
        "dts" to "设备树源码 · DTS", "dtsi" to "设备树包含 · DTSI",
        "ld" to "链接脚本 · LD", "lds" to "链接脚本 · LD",
        "te" to "SELinux 策略", "pc" to "pkg-config 描述",
        "service" to "systemd 服务单元", "socket" to "systemd Socket 单元",
        "timer" to "systemd 定时单元", "desktop" to "Linux 桌面快捷方式",
        "rules" to "udev 规则", "m4" to "Autoconf 宏", "am" to "Automake 配置",
        "ac" to "Autoconf 配置", "ninja" to "构建文件 · Ninja",
        // 苹果
        "pbxproj" to "Xcode 工程文件", "xcconfig" to "Xcode 编译配置",
        "xcscheme" to "Xcode 运行方案", "plist" to "苹果属性列表 · Plist",
        "entitlements" to "苹果权限描述", "storyboard" to "iOS 界面文件 · Storyboard",
        "xib" to "iOS 界面文件 · XIB", "strings" to "苹果本地化字符串",
        "stringsdict" to "苹果复数规则", "pch" to "预编译头 · PCH",
        "swiftinterface" to "Swift 模块接口",
        // 其它常见
        "proto" to "接口定义 · Protobuf", "fbs" to "接口定义 · FlatBuffers",
        "thrift" to "接口定义 · Thrift", "capnp" to "接口定义 · Cap'n Proto",
        "graphql" to "查询语言 · GraphQL", "gql" to "查询语言 · GraphQL",
        "puml" to "图表源码 · PlantUML", "mmd" to "图表源码 · Mermaid",
        "dot" to "图表源码 · Graphviz", "wat" to "WebAssembly 文本",
        "ll" to "LLVM 中间代码", "cu" to "GPU 代码 · CUDA", "cuh" to "GPU 头文件 · CUDA",
        "cl" to "GPU 代码 · OpenCL", "fbs2" to "接口定义 · FlatBuffers",
        "sed" to "脚本 · sed", "raku" to "代码 · Raku", "dhall" to "配置语言 · Dhall",
        "jsonnet" to "配置语言 · Jsonnet", "hjson" to "配置 · Hjson",
        "gcode" to "数控程序 · G-code", "nc" to "数控程序 · G-code", "tap" to "数控程序 · G-code",
        "st" to "PLC 结构化文本", "scl" to "PLC 结构化文本",
        "tla" to "形式化规范 · TLA+", "smt2" to "求解器脚本 · SMT-LIB",
        "lean" to "定理证明 · Lean", "agda" to "定理证明 · Agda",
        "v2" to "定理证明 · Coq", "thy" to "定理证明 · Isabelle",
        "d2" to "图表源码 · D2", "just" to "构建脚本 · Just",
        "jinja" to "模板 · Jinja2", "jinja2" to "模板 · Jinja2", "j2" to "模板 · Jinja2",
        "twig" to "模板 · Twig", "liquid" to "模板 · Liquid", "ejs" to "模板 · EJS",
        "pug" to "模板 · Pug", "mustache" to "模板 · Mustache",
        "cshtml" to "页面 · Razor", "heex" to "模板 · HEEx",
        "erb" to "模板 · ERB", "typ" to "排版源码 · Typst",
        "qmd" to "文档源码 · Quarto", "rego" to "策略 · OPA Rego",
        "cue" to "配置语言 · CUE", "bicep" to "基础设施代码 · Bicep",
        "d" to "代码 · D 语言", "di" to "代码 · D 接口",
        "odin" to "代码 · Odin", "bal" to "代码 · Ballerina",
        "abap" to "代码 · ABAP", "cob" to "代码 · COBOL", "cbl" to "代码 · COBOL",
        "ada" to "代码 · Ada", "adb" to "代码 · Ada 主体", "ads" to "代码 · Ada 规范",
        "ml" to "代码 · OCaml", "mli" to "代码 · OCaml 接口", "sml" to "代码 · Standard ML",
        "fs" to "代码 · F#", "fsi" to "代码 · F# 接口", "fsx" to "脚本 · F#",
        "do" to "代码 · Stata", "ado" to "代码 · Stata", "sas" to "代码 · SAS",
        "wl" to "代码 · Mathematica", "mo" to "代码 · Modelica",
        "vim" to "脚本 · Vim", "vimrc" to "配置 · Vim", "nvim" to "配置 · Neovim",
        "tpl" to "模板文件", "pm" to "代码 · Perl 模块", "pod" to "文档 · POD",
        "hql" to "查询 · HiveQL", "cql" to "查询 · CQL", "psql" to "脚本 · PostgreSQL",
        "pks" to "代码 · Oracle 包规范", "pkb" to "代码 · Oracle 包体",
        "prc" to "代码 · Oracle 存储过程", "fnc" to "代码 · Oracle 函数",
        "trg" to "代码 · Oracle 触发器"
    )

    fun labelOf(ext: String): String? = LABELS[ext.lowercase()]
}
