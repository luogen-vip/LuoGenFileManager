package com.luogen.filehub.data

/**
 * 代码语言识别：把后缀认成具体语言，给代码预览页做语法高亮用。
 * 新增一种语言只要在 LANGS 里加一行。
 */
object CodeLang {

    data class Lang(
        val name: String,
        val exts: Set<String>,
        val lineComment: List<String>,
        val blockComment: Pair<String, String>? = null,
        val keywords: Set<String> = emptySet(),
        val types: Set<String> = emptySet()
    )

    private fun kw(s: String): Set<String> = s.split(' ', '\n').filter { it.isNotBlank() }.toSet()

    private val C_LIKE = kw(
        """
        if else for while do switch case default break continue return goto sizeof typedef struct union enum
        static const extern inline volatile register auto signed unsigned void class public private protected
        virtual override final abstract interface extends implements import package namespace using template typename
        new delete this super try catch finally throw throws synchronized transient instanceof native
        true false null nullptr var val fun let fn func function def lambda when match loop impl trait pub crate mod
        use mut ref async await yield suspend lateinit companion object data sealed open internal
        """.trimIndent()
    )

    val LANGS: List<Lang> = listOf(
        Lang(
            "Kotlin", setOf("kt", "kts", "ktm"),
            listOf("//"),
            "/*" to "*/",
            kw(
                """
                abstract actual annotation as break by catch class companion const constructor continue crossinline
                data delegate do dynamic else enum expect external false field file final finally for fun get if
                import in infix init inline inner interface internal is lateinit lazy noinline null object open operator
                out override package param private property protected public reified return sealed set super suspend
                tailrec this throw true try typealias val value var vararg when where while it
                """.trimIndent()
            ),
            kw("Int Long Short Byte Double Float Boolean Char String Unit Any Nothing List Map Set Array")
        ),
        Lang(
            "Java", setOf("java"),
            listOf("//"),
            "/*" to "*/",
            kw(
                """
                abstract assert boolean break byte case catch char class const continue default do double else enum
                extends final finally float for goto if implements import instanceof int interface long native new
                package private protected public return short static strictfp super switch synchronized this throw
                throws transient try void volatile while var record yield var true false null
                """.trimIndent()
            ),
            kw("String Integer Long Double Float Boolean Byte Short Character Object List Map Set ArrayList HashMap Thread Runnable")
        ),
        Lang(
            "Python", setOf("py", "pyw", "pyi", "pyx", "pxd", "ipynb"),
            listOf("#"),
            null,
            kw(
                """
                and as assert async await break class continue def del elif else except finally for from global if
                import in is lambda nonlocal not or pass raise return try while with yield match case self cls None
                True False
                """.trimIndent()
            ),
            kw("int float str bool list dict set tuple bytes bytearray object type range len print open super")
        ),
        Lang(
            "JavaScript", setOf("js", "mjs", "cjs", "jsx"),
            listOf("//"),
            "/*" to "*/",
            kw(
                """
                async await break case catch class const continue debugger default delete do else export extends
                finally for from function get if import in instanceof let new of return set static super switch
                this throw try typeof var void while with yield true false null undefined
                """.trimIndent()
            ),
            kw("Object Array String Number Boolean Promise JSON Math Date RegExp Map Set Symbol console document window")
        ),
        Lang(
            "TypeScript", setOf("ts", "tsx", "mts", "cts", "d.ts"),
            listOf("//"),
            "/*" to "*/",
            kw(
                """
                abstract any as asserts async await boolean break case catch class const constructor continue declare
                default delete do else enum export extends false finally for from function get if implements import
                in instanceof interface is keyof let module namespace never new null number object of private
                protected public readonly return satisfies set static string super switch symbol this throw true try
                type typeof undefined unique unknown var void while yield
                """.trimIndent()
            ),
            emptySet()
        ),
        Lang(
            "C", setOf("c", "h"),
            listOf("//"),
            "/*" to "*/",
            C_LIKE + kw("int char float double struct void unsigned signed long short const static extern typedef"),
            kw("size_t FILE NULL printf malloc free")
        ),
        Lang(
            "C++", setOf("cpp", "cc", "cxx", "c++", "hpp", "hh", "hxx", "inl", "ipp", "tpp"),
            listOf("//"),
            "/*" to "*/",
            C_LIKE + kw("class namespace template typename public private protected virtual override operator friend"),
            kw("std vector string map set unique_ptr shared_ptr size_t")
        ),
        Lang(
            "C#", setOf("cs", "csx"),
            listOf("//"),
            "/*" to "*/",
            C_LIKE + kw("namespace using var async await partial sealed record get set value"),
            kw("string int long double float bool object var List Dictionary Task")
        ),
        Lang(
            "Go", setOf("go"),
            listOf("//"),
            "/*" to "*/",
            kw(
                """
                break case chan const continue default defer else fallthrough for func go goto if import interface
                map package range return select struct switch type var nil true false iota make new len cap append
                """.trimIndent()
            ),
            kw("int int8 int16 int32 int64 uint float32 float64 string byte rune bool error any")
        ),
        Lang(
            "Rust", setOf("rs"),
            listOf("//"),
            "/*" to "*/",
            kw(
                """
                as async await break const continue crate dyn else enum extern false fn for if impl in let loop
                match mod move mut pub ref return self Self static struct super trait true type unsafe use where
                while
                """.trimIndent()
            ),
            kw("i8 i16 i32 i64 i128 u8 u16 u32 u64 usize isize f32 f64 bool char str String Vec Option Result Box")
        ),
        Lang(
            "Swift", setOf("swift"),
            listOf("//"),
            "/*" to "*/",
            kw(
                """
                associatedtype class deinit enum extension fileprivate func import init inout internal let open
                operator private protocol public rethrows static struct subscript typealias var break case continue
                default defer do else fallthrough for guard if in repeat return switch where while as catch is nil
                super self Self throw throws try true false async await actor
                """.trimIndent()
            ),
            kw("Int String Double Float Bool Array Dictionary Set Optional Any")
        ),
        Lang(
            "PHP", setOf("php", "php3", "php4", "php5", "php7", "phtml"),
            listOf("//", "#"),
            "/*" to "*/",
            kw(
                """
                abstract and array as break callable case catch class clone const continue declare default do echo
                else elseif empty enddeclare endfor endforeach endif endswitch endwhile extends final finally fn for
                foreach function global goto if implements include include_once instanceof insteadof interface isset
                list match namespace new or print private protected public require require_once return static switch
                throw trait try unset use var while xor yield true false null
                """.trimIndent()
            ),
            emptySet()
        ),
        Lang(
            "Ruby", setOf("rb", "rake", "gemspec", "ru"),
            listOf("#"),
            null,
            kw(
                """
                alias and begin break case class def defined? do else elsif end ensure false for if in module next
                nil not or redo rescue retry return self super then true undef unless until when while yield require
                attr_accessor attr_reader
                """.trimIndent()
            ),
            emptySet()
        ),
        Lang(
            "Lua", setOf("lua"),
            listOf("--"),
            "--[[" to "]]",
            kw("and break do else elseif end false for function goto if in local nil not or repeat return then true until while"),
            emptySet()
        ),
        Lang(
            "Shell", setOf("sh", "bash", "zsh", "fish", "ksh", "csh", "command"),
            listOf("#"),
            null,
            kw("if then else elif fi for while until do done case esac function return local export readonly in select time"),
            emptySet()
        ),
        Lang(
            "PowerShell", setOf("ps1", "psm1", "psd1"),
            listOf("#"),
            "<#" to "#>",
            kw("begin break catch class continue data define do dynamicparam else elseif end enum exit filter finally for foreach from function if in param process return switch throw trap try until using var while"),
            emptySet()
        ),
        Lang(
            "Batch", setOf("bat", "cmd", "btm"),
            listOf("rem", "::"),
            null,
            kw("echo set if else goto call for in do exit not exist defined errorlevel"),
            emptySet()
        ),
        Lang(
            "SQL", setOf("sql", "ddl", "dml"),
            listOf("--"),
            "/*" to "*/",
            kw(
                """
                select from where insert into values update set delete create table alter drop index view join inner
                left right outer full on group by order having limit offset union all distinct as and or not null
                primary key foreign references default unique check case when then else end exists between like in
                """.trimIndent()
            ),
            kw("int varchar text date datetime timestamp boolean decimal numeric bigint serial")
        ),
        Lang(
            "HTML", setOf("html", "htm", "xhtml", "shtml", "vue", "svelte", "astro", "hbs"),
            listOf("<!--"),
            "<!--" to "-->",
            kw("html head body div span a p img video audio canvas svg table tr td th ul li ol h1 h2 h3 h4 h5 h6 form input button script style link meta title section header footer nav main template slot"),
            emptySet()
        ),
        Lang(
            "CSS", setOf("css", "scss", "sass", "less", "styl"),
            listOf("//"),
            "/*" to "*/",
            kw("import media keyframes font-face supports hover active focus before after root"),
            emptySet()
        ),
        Lang(
            "Dart", setOf("dart"),
            listOf("//"),
            "/*" to "*/",
            kw("abstract as assert async await break case catch class const continue default deferred do dynamic else enum export extends extension external factory false final finally for Function get if implements import in interface is late library mixin new null on operator part required rethrow return set show static super switch sync this throw true try typedef var void while with yield"),
            emptySet()
        ),
        Lang(
            "Scala", setOf("scala", "sc"),
            listOf("//"),
            "/*" to "*/",
            kw("abstract case catch class def do else extends false final finally for forSome if implicit import lazy match new null object override package private protected return sealed super this throw trait try true type val var while with yield given using enum"),
            emptySet()
        ),
        Lang(
            "Groovy", setOf("groovy", "gradle", "gvy"),
            listOf("//"),
            "/*" to "*/",
            kw("abstract as assert break case catch class const continue def default do else enum extends final finally for goto if implements import in instanceof interface native new package private protected public return static strictfp super switch synchronized this throw throws trait transient try void volatile while"),
            emptySet()
        ),
        Lang(
            "R", setOf("r", "rmd", "rnw"),
            listOf("#"),
            null,
            kw("if else repeat while function for in next break TRUE FALSE NULL Inf NaN NA library require return"),
            emptySet()
        ),
        Lang(
            "MATLAB", setOf("m", "mlx"),
            listOf("%"),
            "%{" to "%}",
            kw("function end if else elseif for while break continue return switch case otherwise try catch global persistent classdef properties methods"),
            emptySet()
        ),
        Lang(
            "Objective-C", setOf("mm"),
            listOf("//"),
            "/*" to "*/",
            kw("interface implementation protocol property synthesize import end if else for while return self super nil YES NO"),
            emptySet()
        ),
        Lang(
            "Vue", setOf("vue2"),
            listOf("//"),
            "<!--" to "-->",
            kw("template script style setup lang export default data methods computed watch props components"),
            emptySet()
        ),
        Lang(
            "Verilog", setOf("v", "sv", "svh", "vh"),
            listOf("//"),
            "/*" to "*/",
            kw("module endmodule input output inout wire reg assign always initial begin end if else case endcase for while function task posedge negedge"),
            emptySet()
        ),
        Lang(
            "VHDL", setOf("vhd", "vhdl"),
            listOf("--"),
            null,
            kw("library use entity architecture begin end is port map signal process if then else elsif case when others"),
            emptySet()
        ),
        Lang(
            "Haskell", setOf("hs", "lhs"),
            listOf("--"),
            "{-" to "-}",
            kw("module where import data type newtype class instance deriving do let in if then else case of"),
            emptySet()
        ),
        Lang(
            "Elixir", setOf("ex", "exs"),
            listOf("#"),
            null,
            kw("def defp defmodule defmacro do end if else unless case cond for with fn when import alias use require raise try rescue after"),
            emptySet()
        ),
        Lang(
            "Erlang", setOf("erl", "hrl"),
            listOf("%"),
            null,
            kw("module export import record spec type case of end if when fun receive after try catch begin"),
            emptySet()
        ),
        Lang(
            "Clojure", setOf("clj", "cljs", "cljc", "edn"),
            listOf(";"),
            null,
            kw("def defn defmacro let fn if do loop recur cond case when ns require import quote var try catch finally"),
            emptySet()
        ),
        Lang(
            "Assembly", setOf("asm", "s", "nasm", "masm", "a51"),
            listOf(";"),
            null,
            kw("mov add sub mul div cmp jmp je jne jz jnz call ret push pop lea inc dec and or xor not shl shr section global db dw dd"),
            emptySet()
        ),
        Lang(
            "Makefile", setOf("mk", "mak", "makefile"),
            listOf("#"),
            null,
            kw("ifeq ifneq ifdef ifndef else endif include define endef export unexport override"),
            emptySet()
        ),
        Lang(
            "CMake", setOf("cmake"),
            listOf("#"),
            null,
            kw("cmake_minimum_required project add_executable add_library target_link_libraries find_package include_directories set if else elseif endif foreach endforeach function endfunction"),
            emptySet()
        ),
        Lang(
            "Gradle", setOf("gradle2"),
            listOf("//"),
            "/*" to "*/",
            kw("plugins android dependencies implementation api compileOnly testImplementation buildTypes defaultConfig signingConfigs repositories buildscript allprojects tasks"),
            emptySet()
        ),
        Lang(
            "Protocol Buffers", setOf("proto", "proto3"),
            listOf("//"),
            "/*" to "*/",
            kw("syntax package import option message enum service rpc returns repeated optional required reserved oneof map"),
            emptySet()
        ),
        Lang(
            "GraphQL", setOf("graphql", "gql", "graphqls"),
            listOf("#"),
            null,
            kw("query mutation subscription fragment type interface union enum input scalar schema extend directive"),
            emptySet()
        ),
        Lang(
            "JSON", setOf("json", "jsonc", "json5", "geojson", "topojson", "har", "jsonl", "ndjson", "avsc", "webmanifest"),
            listOf("//"),
            "/*" to "*/",
            kw("true false null"),
            emptySet()
        ),
        Lang(
            "YAML", setOf("yaml", "yml", "yaml2", "yml2"),
            listOf("#"),
            null,
            kw("true false null yes no on off"),
            emptySet()
        ),
        Lang(
            "TOML", setOf("toml", "cargo", "poetry"),
            listOf("#"),
            null,
            kw("true false"),
            emptySet()
        ),
        Lang(
            "INI / 配置", setOf("ini", "cfg", "conf", "properties", "env", "editorconfig", "gitconfig", "npmrc", "yarnrc", "htaccess", "browserslistrc", "babelrc"),
            listOf(";", "#"),
            null,
            emptySet(),
            emptySet()
        ),
        Lang(
            "Markdown", setOf("md", "markdown", "mdown", "mkd", "mdx", "rst", "adoc", "asciidoc", "textile", "org"),
            listOf(">"),
            null,
            emptySet(),
            emptySet()
        ),
        Lang(
            "Dockerfile", setOf("dockerfile", "containerfile"),
            listOf("#"),
            null,
            kw("FROM RUN CMD LABEL MAINTAINER EXPOSE ENV ADD COPY ENTRYPOINT VOLUME USER WORKDIR ARG ONBUILD HEALTHCHECK SHELL"),
            emptySet()
        ),
        Lang(
            "Terraform / HCL", setOf("tf", "tfvars", "hcl", "nomad"),
            listOf("#", "//"),
            "/*" to "*/",
            kw("resource data variable output module provider locals terraform for_each depends_on count"),
            emptySet()
        ),
        Lang(
            "Nix", setOf("nix"),
            listOf("#"),
            "/*" to "*/",
            kw("let in with rec inherit if then else assert import builtins derivation"),
            emptySet()
        ),
        Lang(
            "Zig", setOf("zig"),
            listOf("//"),
            null,
            kw("const var fn pub export extern inline noinline comptime usingnamespace struct enum union error defer errdefer try catch if else while for switch return break continue"),
            emptySet()
        ),
        Lang(
            "Nim", setOf("nim", "nims"),
            listOf("#"),
            null,
            kw("proc func method template macro iterator type var let const if elif else case of when for while return discard import from export object ref ptr"),
            emptySet()
        ),
        Lang(
            "Julia", setOf("jl"),
            listOf("#"),
            "#=" to "=#",
            kw("function end if else elseif for while begin let do try catch finally return module using import struct mutable quote macro where"),
            emptySet()
        ),
        Lang(
            "Fortran", setOf("f", "f90", "f95", "f03", "for2"),
            listOf("!"),
            null,
            kw("program subroutine function end if then else do while integer real complex character logical module use implicit none call return"),
            emptySet()
        ),
        Lang(
            "Pascal", setOf("pas", "pp", "dpr", "lpr"),
            listOf("//"),
            "{" to "}",
            kw("program unit interface implementation uses begin end if then else for while repeat until case of record class procedure function var const type"),
            emptySet()
        ),
        Lang(
            "Visual Basic", setOf("vb", "vbs", "bas", "frm", "cls2"),
            listOf("'"),
            null,
            kw("dim as if then else elseif end sub function for next while wend do loop select case with module class public private property set let"),
            emptySet()
        ),
        Lang(
            "CoffeeScript", setOf("coffee"),
            listOf("#"),
            "###" to "###",
            kw("if then else unless for while until loop switch when class extends return new this super do try catch finally"),
            emptySet()
        ),
        Lang(
            "Solidity", setOf("sol"),
            listOf("//"),
            "/*" to "*/",
            kw("pragma contract interface library function modifier event struct enum mapping public private internal external payable view pure returns if else for while require assert revert emit new memory storage calldata"),
            emptySet()
        ),
        Lang(
            "GDScript（Godot）", setOf("gd"),
            listOf("#"),
            null,
            kw("func var const signal class_name extends if elif else for while match return break continue pass await yield self"),
            emptySet()
        ),
        Lang(
            "GLSL / 着色器", setOf("glsl", "vert", "frag", "hlsl", "shader", "wgsl", "metal"),
            listOf("//"),
            "/*" to "*/",
            kw("uniform varying attribute in out void if else for while return discard const precision highp mediump lowp struct layout"),
            emptySet()
        ),
        Lang(
            "LaTeX", setOf("tex", "ltx", "latex", "sty", "cls", "bib"),
            listOf("%"),
            null,
            kw("documentclass usepackage begin end section subsection chapter title author date maketitle label ref cite bibliography item"),
            emptySet()
        ),
        Lang(
            "Jupyter Notebook", setOf("nb"),
            listOf("#"),
            null,
            emptySet(),
            emptySet()
        ),
        Lang(
            "Emacs Lisp", setOf("el"),
            listOf(";"),
            null,
            kw("defun defvar setq let let* if cond when unless progn lambda interactive provide require"),
            emptySet()
        ),
        Lang(
            "Lisp / Scheme", setOf("lisp", "lsp", "scm", "ss", "rkt"),
            listOf(";"),
            "#|" to "|#",
            kw("define lambda if cond else let letrec begin set! quote car cdr cons list"),
            emptySet()
        ),
        Lang(
            "Prolog", setOf("pro", "plg"),
            listOf("%"),
            "/*" to "*/",
            kw("is not mod assert retract findall fail true"),
            emptySet()
        ),
        Lang(
            "Raku / Perl", setOf("pl", "pl6", "p6", "pm", "t"),
            listOf("#"),
            null,
            kw("use my our sub if else elsif unless while for foreach return last next package require strict warnings"),
            emptySet()
        ),
        Lang(
            "Crystal", setOf("cr"),
            listOf("#"),
            null,
            kw("def end if else elsif unless while until class module struct enum fun macro require include extend"),
            emptySet()
        ),
        Lang(
            "Haxe", setOf("hx"),
            listOf("//"),
            "/*" to "*/",
            kw("class interface enum typedef function var if else for while do switch case return new package import extends implements"),
            emptySet()
        ),
        Lang(
            "Vala", setOf("vala", "vapi"),
            listOf("//"),
            "/*" to "*/",
            kw("class interface struct enum namespace using public private protected internal if else for while do switch return new signal"),
            emptySet()
        ),
        Lang(
            "AppleScript", setOf("applescript", "scpt"),
            listOf("--"),
            "(*" to "*)",
            kw("tell end set to if then else repeat return property on"),
            emptySet()
        ),
        Lang(
            "AutoHotkey", setOf("ahk", "ahk2"),
            listOf(";"),
            "/*" to "*/",
            kw("if else loop while return goto global local static function class"),
            emptySet()
        ),
        Lang(
            "Tcl", setOf("tcl", "tk"),
            listOf("#"),
            null,
            kw("proc if else elseif while for foreach switch return set unset global namespace upvar"),
            emptySet()
        ),
        Lang(
            "AWK", setOf("awk"),
            listOf("#"),
            null,
            kw("BEGIN END print printf if else while for next exit function"),
            emptySet()
        ),
        Lang(
            "Starlark / Bazel", setOf("bzl", "star", "bazel"),
            listOf("#"),
            null,
            kw("def if elif else for in load return lambda rule attr glob select"),
            emptySet()
        ),
        Lang(
            "Gleam", setOf("gleam"),
            listOf("//"),
            null,
            kw("pub fn type case let import as use if todo panic assert"),
            emptySet()
        ),
        Lang(
            "Elm", setOf("elm"),
            listOf("--"),
            "{-" to "-}",
            kw("module import exposing type alias if then else case of let in port"),
            emptySet()
        )
    )

    private val BY_EXT: Map<String, Lang> = run {
        val m = HashMap<String, Lang>()
        LANGS.forEach { l -> l.exts.forEach { e -> if (!m.containsKey(e)) m[e] = l } }
        m
    }

    val EXT: Set<String> get() = BY_EXT.keys + CodeLangMore.EXT

    /** 主表里没有的，去扩充表（安卓/Windows/Linux/苹果那一批）里再找一次 */
    fun of(ext: String): Lang? = BY_EXT[ext.lowercase()] ?: CodeLangMore.of(ext)

    fun ofName(name: String): Lang? =
        of(name.substringAfterLast('.', "")) ?: CodeLangMore.ofName(name)

    fun labelOf(ext: String): String? = of(ext)?.let { "代码 · ${it.name}" }
}
