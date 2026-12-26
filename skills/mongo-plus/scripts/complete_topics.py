"""Refresh generated sections only. Reviewed examples and usage notes stay in Markdown."""
import json,re
from scan_sources import S, R

def load(name):
    return json.loads((S/'audit'/name).read_text(encoding='utf8'))

T = load('source-inventory.json')['types']
CAP = load('capabilities.json')

def write(path, text):
    (S/path).write_text(text, encoding='utf8', newline='\n')

config = 'references/configuration.md'
heading = '## 当前配置字段与默认值'
prefix = (S/config).read_text(encoding='utf8').split(heading,1)[0]
write(config, prefix.rstrip()+'\n\n'+heading+'\n\n以下列出字段声明。未初始化的引用类型默认为 null，基本类型遵循 Java 默认值。\n')
for name in ['BaseProperty','MongoDBConnectProperty','MongoDBConfigurationProperty','MongoDBCollectionProperty','MongoDBFieldProperty','MongoLogicDelProperty','LogicProperty','MongoEncryptorProperty','MongoSpringProperty','MongoDBLogProperty','SensitiveWordConfigurationProperty']:
    t=next(t for t in T if t['simpleName']==name)
    raw=(R/t['path']).read_text(encoding='utf8')
    rows=re.findall(r'^\s*private\s+(?!static)([\w<>?, .]+?)\s+(\w+)\s*(?:=\s*([^;]+))?;',raw,re.M)
    with (S/'references/configuration.md').open('a',encoding='utf8',newline='\n') as f:
        f.write(f'\n### {name}\n\n`import {t["name"]};`；`{t["path"]}`。\n\n| 字段（配置使用kebab-case） | Java类型 | 默认声明 |\n|---|---|---|\n')
        for typ,n,val in rows:f.write(f'| `{n}` | `{typ}` | `{val.strip() if val else "未初始化"}` |\n')
        if not rows:f.write('| 继承字段 | 见父配置类 | 见父配置类 |\n')

FAMILIES={
'data-access':lambda t:t['name'].split('.')[2] in ['mapper','repository','service'],
'query':lambda t:t['simpleName'] in ['BaseCondition','ProjectionBuilder'] or '.conditions.interfaces.query.' in t['name'] or t['simpleName'] in ['QueryWrapper','ChainQuery','QueryChainWrapper','AbstractChainWrapper','Wrappers','Projection','LambdaQueryChainWrapper','Wrapper','ChainWrappers','FieldChain','FreeFieldChain','SFunction','Filters','TextSearchOptions'],
'update':lambda t:'.conditions.interfaces.update.' in t['name'] or t['simpleName'] in ['UpdateWrapper','ChainUpdate','UpdateChainWrapper','LambdaUpdateChainWrapper','PushOptions','OptimisticLockerInterceptor','Retry','UpdateRetryResult'],
'aggregation':lambda t:'.aggregate.' in t['name'] and '.pipeline.' not in t['name'],
'expressions':lambda t:'.aggregate.pipeline.' in t['name'] or t['simpleName']=='ConditionOperators',
'mapping':lambda t:'.encryptor.' in t['name'] or '.incrementer.id.' in t['name'] or t['simpleName']=='EncryptorUtil' or '.mapping.' in t['name'] or '.strategy.mapping.' in t['name'] or '.strategy.conversion.' in t['name'] or t['simpleName'] in ['TypeHandler','MetaObjectHandler','AutoFillMetaObject','IdGenerateHandler','IdentifierGenerator','IdWorker','ExtraFieldsHolder','DataBindHandler','FieldBindHandler','DBRefHandler'],
'extensions':lambda t:'.interceptor.' in t['name'] or '.listener.' in t['name'] or '.handlers.' in t['name'] or '.codecs.' in t['name'] or '.aware.' in t['name'] or t['simpleName'] in ['HandlerCache','MappingCache','ConversionCache','MongoPlusRegistry','MongoShellConverter'],
'management':lambda t:'.context.' in t['name'] or t['simpleName']=='UrlJoint' or '.property.' in t['name'] or '.manager.' in t['name'] or '.transactional.' in t['name'] or '.index.' in t['name'] or t['simpleName'] in ['Configuration','MongoClientFactory','LogicDeleteHandler','LogicRemove','GridFSBucketManager','BaseProperty','AutoUtil'],
'integration':lambda t:t['module'] in ('mongo-plus-boot','mongo-plus-boot-starter','mongo-plus-boot4-starter','mongo-plus-solon-plugin') and '.transactional.' not in t['name'],
'optional-modules':lambda t:t['module'] in ['mongo-plus-sensitive-word','mongo-plus-sharding','mongo-plus-sharding-boot-starter'],
'utilities':lambda t:'.domain.' in t['name'] or t['module']=='mongo-plus-indexer' or '.bson.' in t['name'] or '.model.' in t['name'] or t['module']=='mongo-plus-annotation' and t['kind']=='ENUM'
}
for family,pred in FAMILIES.items():
    chosen=[t for t in T if pred(t) and t['kind']!='ANNOTATION_TYPE']
    preferred = {
        'query': ['QueryWrapper','Wrappers','ChainQuery','Eq','SFunction','FieldChain'],
        'update': ['UpdateWrapper','ChainUpdate','Set','Inc','Pull'],
        'data-access': ['MongoMapper','IRepository','IService','BaseMapper'],
        'aggregation': ['AggregateWrapper','Aggregate'],
    }.get(family, [])
    chosen.sort(key=lambda t: (t['simpleName'] == 'Filters',
                              preferred.index(t['simpleName']) if t['simpleName'] in preferred else len(preferred)))
    lines=[f'# 当前公开API签名：{family}\n\n这些是本次AST提取的声明签名，用于import、泛型和重载选择；不是各方法已经运行的证明。不含方法体，不替代[业务专题](../verification.md)中的真实命令验证。\n']
    if family in ('query','update','aggregation','data-access'):
        lines.append('\n有实体时先找 `SFunction` 重载。普通条件用 [QueryWrapper](../query.md) 或 [UpdateWrapper](../update.md) 的专用方法。签名中的 Children 指当前构造器类型。\n')
    for t in chosen:
        lines.append(f'\n## {t["name"]} · {t["module"]}\n\n`import {t["name"]};`\n\n声明 `{t["path"]}:{t["line"]}`。类型：{t["kind"]}；类型参数 `{", ".join(t["typeParameters"]) or "无"}`；继承或实现 `{", ".join(([t["extends"]] if t["extends"] != "null" else []) + t["implements"]) or "无显式声明"}`。\n\n参数类型的原声明import（含Driver值类型，通配符按对应包解析）：\n\n```text\n'+''.join(line.strip() + '\n' for line in t.get('imports',[]))+'```\n\n公开声明签名（interface成员隐含public；static/default保留）：\n\n```text\n')
        # Show method references before string overloads without reordering unrelated methods.
        ordered = {}
        for m in t['methods']:
            ordered.setdefault(m['name'], []).append(m)
        for m in (item for group in ordered.values() for item in sorted(group,
                  key=lambda x: (not any('SFunction<' in p for p in x['parameters']), len(x['parameters'])))):
            generic='<'+', '.join(m['typeParameters'])+'> ' if m['typeParameters'] else ''
            name=t['simpleName'] if m['name']=='<init>' else m['name']
            ret='' if m['return']=='null' else m['return']+' '
            annotation=' '.join(m['annotations'])+' ' if m['annotations'] else ''
            modifiers=' '.join(m.get('modifiers',[]))+' ' if m.get('modifiers') else ''
            throws = ' throws ' + ', '.join(m['throws']) if m['throws'] else ''
            lines.append(re.sub(r'\s+',' ',annotation+modifiers+generic+ret+name+'('+', '.join(m['parameters'])+')'+throws+';')+'\n')
        if not t['methods']:lines.append('(无直接声明的公开方法；检查继承接口)\n')
        if t['kind']=='ENUM':lines.append('枚举项: '+', '.join(f['name'] for f in t['fields'] if f['type']==t['simpleName'])+'\n')
        lines.append('```\n')
    write(f'references/api/{family}.md',''.join(lines))
write('references/api/index.md','# 公开API分族签名导航\n\n按主题核对 import、类型参数与实际重载。以下为显式声明，继承的方法还需查看父类和接口。查询从 QueryWrapper、ChainQuery、Eq 开始，写入看 UpdateWrapper 和 ChainUpdate。优先选择有实体 getter 的方法。能力选择以[能力目录](../../capabilities.md)为准，公开类型与所属专题见[类型矩阵](../../audit/public-types.md)。\n\n'+''.join(f'- [{x}]({x}.md)\n' for x in FAMILIES))
for topic in sorted({c['topic'] for c in CAP}):
    path=f'references/{topic}.md';text=(S/path).read_text(encoding='utf8');marker='\n<!-- CAPABILITY_ROWS -->\n';text=text.split(marker)[0]
    text=text.rstrip()+'\n\n<!-- CAPABILITY_ROWS -->\n## 对应盘点项\n\n'
    for c in CAP:
        if c['topic']==topic:text+=f'- **{c["id"]} {c["name"]}**：`'+ '`, `'.join(c['apis'])+'`。\n'
    text+='\n源码位置和注册/限制见[能力矩阵](../capabilities.md)；精确重载见[分族签名](api/index.md)；未逐一运行的重载保持UNVERIFIED。\n'
    write(path,text)
print('Completed',len({c['topic'] for c in CAP}),'topics and',len(FAMILIES),'API families')
