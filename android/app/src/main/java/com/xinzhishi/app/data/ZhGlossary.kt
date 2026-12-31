package com.xinzhishi.app.data

import java.text.Normalizer

/** One concept per line: Chinese, preferred English query, then aliases. */
object ZhGlossary {
    data class Term(val zh: String, val english: List<String>, val weight: Int)

    private val words = Regex("[a-z0-9αβδ]+")
    private fun normalize(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase()
    private fun tokens(text: String) = words.findAll(normalize(text)).map { it.value }.toList()
    private fun key(text: String) = tokens(text).joinToString(" ")

    val entries: List<Term> by lazy {
        dictionary.lineSequence().filter { it.isNotBlank() }.map { line ->
            val parts = line.trim().split('|')
            val weight = when {
                parts[0] in setOf("材料", "电池", "界面", "电极", "表征", "催化", "原位") -> 1
                else -> 2 + tokens(parts[1]).size
            }
            Term(parts.first(), parts.drop(1), weight)
        }.toList()
    }
    private val byChinese by lazy { entries.associateBy { normalize(it.zh) } }
    private val byEnglish by lazy {
        buildMap<String, Term> {
            for (term in ZhGlossary.entries) for (alias in term.english) {
                val phrase = key(alias)
                put(phrase, term)
                if (phrase.endsWith("y")) put(phrase.dropLast(1) + "ies", term)
                if (!phrase.endsWith("s")) put(phrase + "s", term)
            }
        }
    }
    private val maxWords by lazy { byEnglish.keys.maxOf { it.count { c -> c == ' ' } + 1 } }

    fun lookup(tag: String): Term? {
        val normalized = normalize(tag.trim())
        return byChinese[normalized] ?: if (normalized.any { it in '一'..'龥' }) null else byEnglish[key(tag)]
    }

    /** Longest match at each position. Token boundaries keep short acronyms out of unrelated words. */
    fun match(text: String): List<Term> {
        val matches = linkedSetOf<Term>()
        val input = normalize(text)
        if (input.any { it in '一'..'龥' }) {
            byChinese.forEach { (phrase, term) -> if (phrase in input) matches.add(term) }
        }
        val parts = tokens(text)
        var start = 0
        while (start < parts.size) {
            var end = minOf(parts.size, start + maxWords)
            while (end > start) {
                val term = byEnglish[parts.subList(start, end).joinToString(" ")]
                if (term != null) {
                    matches.add(term)
                    break
                }
                end--
            }
            start = maxOf(start + 1, end)
        }
        return matches.sortedByDescending { it.weight }
    }

    private const val dictionary = """
锂硫电池|lithium sulfur battery|li s battery|li s cell|li s|lithium sulfur
多硫化物穿梭|polysulfide shuttle
穿梭效应|shuttle effect
多硫化锂|lithium polysulfide|LiPSs
多硫化物|polysulfide
单原子催化|single atom catalysis|single atom catalyst
单原子位点|single atom site
硫氧化还原|sulfur redox
硫载体|sulfur host
硫正极|sulfur cathode
硫化锂|lithium sulfide|Li2S
四硫化锂|Li2S4
六硫化锂|Li2S6
八硫化锂|Li2S8
二硫化锂|Li2S2
单质硫|elemental sulfur
硫负载量|sulfur loading
硫利用率|sulfur utilization
电解液硫比|electrolyte to sulfur ratio|E/S ratio
贫电解液|lean electrolyte
硫转化|sulfur conversion
多硫化物转化|polysulfide conversion
硫物种|sulfur speciation
硫化聚丙烯腈|sulfurized polyacrylonitrile
双向催化|bidirectional catalysis
双功能催化剂|bifunctional catalyst
锂枝晶|lithium dendrite
锂金属电池|lithium metal battery
锂金属负极|lithium metal anode
锂金属|lithium metal
无负极电池|anode free battery
锂离子电池|lithium ion battery|Li ion battery|LIBs
锂离子|lithium ion|Li ion
钾锰氧|potassium manganese oxide|K MnO2|KxMnO2
α-MnO₂|alpha MnO2|α MnO2|alpha manganese dioxide
β-MnO₂|beta MnO2|β MnO2
δ-MnO₂|delta MnO2|δ MnO2
二氧化锰|manganese dioxide|MnO2
锰氧化物|manganese oxide
锰溶解|manganese dissolution|Mn dissolution
锰价态|Mn valence|manganese valence
钾离子嵌入|potassium intercalation|potassium intercalated
钾离子电池|potassium ion battery
隧道结构|tunnel structure|tunnel type
层状氧化物|layered oxide
层间距|interlayer spacing
尖晶石|spinel
锰酸锂|lithium manganate|LiMn2O4
姜泰勒畸变|Jahn Teller distortion
水系锌离子电池|aqueous zinc ion battery|aqueous Zn ion battery|AZIBs
锌离子电池|zinc ion battery|Zn ion battery
锌负极|zinc anode|Zn anode
水系电池|aqueous battery|aqueous metal battery
锌空气电池|zinc air battery|zinc air
锂空气电池|lithium air battery
钠离子电池|sodium ion battery|Na ion battery
钠硫电池|sodium sulfur battery
镁离子电池|magnesium ion battery
铝离子电池|aluminum ion battery
液流电池|flow battery
全钒液流电池|vanadium redox flow battery
燃料电池|fuel cell
固态电池|solid state battery
全固态电池|all solid state battery
固态电解质|solid electrolyte|solid state electrolyte
聚合物电解质|polymer electrolyte
凝胶电解质|gel electrolyte
硫化物电解质|sulfide electrolyte
氧化物电解质|oxide electrolyte
卤化物电解质|halide electrolyte
石榴石|garnet
磷酸铁锂|lithium iron phosphate|LiFePO4|LFP
钴酸锂|lithium cobalt oxide|LiCoO2
高镍正极|high nickel cathode|Ni rich cathode
镍钴锰三元材料|NCM811|NMC811|nickel cobalt manganese
硬碳|hard carbon
软碳|soft carbon
石墨负极|graphite anode
硅负极|silicon anode
硅碳复合材料|silicon carbon composite
超级电容器|supercapacitor
赝电容|pseudocapacitance
双电层|electric double layer
软包电池|pouch cell
扣式电池|coin cell
全电池|full cell
半电池|half cell
热失控|thermal runaway
快充|fast charging
能量密度|energy density
功率密度|power density
比容量|specific capacity
面容量|areal capacity
可逆容量|reversible capacity
放电容量|discharge capacity
容量保持率|capacity retention
容量衰减|capacity decay|capacity fading
库仑效率|coulombic efficiency
循环稳定性|cycling stability
循环寿命|cycle life
倍率性能|rate capability|rate performance
电压滞后|voltage hysteresis
开路电压|open circuit voltage|OCV
过电位|overpotential
极化|polarization
自放电|self discharge
充放电|charge discharge|charging and discharging
恒电流充放电|galvanostatic charge discharge|GCD
循环伏安法|cyclic voltammetry|CV
线性扫描伏安法|linear sweep voltammetry|LSV
电化学阻抗谱|electrochemical impedance spectroscopy|EIS
弛豫时间分布|distribution of relaxation times|DRT
恒电流间歇滴定|galvanostatic intermittent titration technique|GITT
恒电位间歇滴定|potentiostatic intermittent titration technique|PITT
计时安培法|chronoamperometry
塔菲尔斜率|Tafel slope
电荷转移电阻|charge transfer resistance|Rct
电荷转移动力学|charge transfer kinetics
扩散系数|diffusion coefficient
离子电导率|ionic conductivity
电子电导率|electronic conductivity
迁移数|transference number
交流阻抗|AC impedance
等效电路|equivalent circuit
奈奎斯特图|Nyquist plot
波特图|Bode plot
电化学稳定窗口|electrochemical stability window
电化学活性面积|electrochemically active surface area|ECSA
X射线衍射|X ray diffraction|XRD
X射线光电子能谱|X ray photoelectron spectroscopy|XPS
X射线吸收谱|X ray absorption spectroscopy|XAS
X射线吸收近边结构|XANES
扩展X射线吸收精细结构|EXAFS
X射线荧光|X ray fluorescence|XRF
原子力显微镜|atomic force microscopy|AFM
透射电子显微镜|transmission electron microscopy|TEM
高分辨透射电镜|high resolution TEM|HRTEM
扫描透射电子显微镜|scanning transmission electron microscopy|STEM
扫描电子显微镜|scanning electron microscopy|SEM
电子能量损失谱|electron energy loss spectroscopy|EELS
能量色散X射线谱|energy dispersive X ray spectroscopy|EDX|EDS
拉曼光谱|Raman spectroscopy|Raman
傅里叶变换红外光谱|Fourier transform infrared spectroscopy|FTIR
核磁共振|nuclear magnetic resonance|NMR
顺磁共振|electron paramagnetic resonance|EPR
紫外可见光谱|UV vis spectroscopy|UV vis
原子吸收光谱|atomic absorption spectroscopy|AAS
质谱|mass spectrometry
热重分析|thermogravimetric analysis|TGA
差示扫描量热|differential scanning calorimetry|DSC
中子衍射|neutron diffraction
同步辐射|synchrotron
Rietveld精修|Rietveld refinement|Rietveld
原位表征|in situ characterization
原位|in situ
工况表征|operando
非原位|ex situ
选区电子衍射|selected area electron diffraction|SAED
深度剖析|depth profiling
密度泛函理论|density functional theory|DFT
第一性原理|first principles|ab initio
VASP计算|Vienna ab initio simulation package|VASP
平面波|plane wave
赝势|pseudopotential
交换关联泛函|exchange correlation functional
广义梯度近似|generalized gradient approximation|GGA
杂化泛函|hybrid functional
色散校正|dispersion correction
范德华力|van der Waals
吸附能|adsorption energy
结合能|binding energy
形成能|formation energy
表面能|surface energy
自由能|free energy
吉布斯自由能|Gibbs free energy
能垒|energy barrier
扩散能垒|diffusion barrier
迁移能垒|migration barrier
分解能垒|decomposition barrier
过渡态|transition state
最小能量路径|minimum energy path
弹性带法|nudged elastic band|NEB
态密度|density of states|DOS
分波态密度|projected density of states|PDOS
d带中心|d band center|d band centre
能带结构|band structure
带隙|band gap|bandgap
费米能级|Fermi level
功函数|work function
差分电荷密度|charge density difference|differential charge density
电荷密度|charge density
Bader电荷|Bader charge
电子局域函数|electron localization function|ELF
自旋极化|spin polarization
电子结构|electronic structure
晶体轨道哈密顿布居|crystal orbital Hamilton population|COHP
声子谱|phonon spectrum|phonon dispersion
声子|phonon
布里渊区|Brillouin zone
晶格常数|lattice constant|lattice parameter
晶格畸变|lattice distortion
氧空位|oxygen vacancy
硫空位|sulfur vacancy
阳离子空位|cation vacancy
点缺陷|point defect
缺陷工程|defect engineering
晶界|grain boundary
表面重构|surface reconstruction
相变|phase transition
相图|phase diagram
晶体结构|crystal structure
晶面|crystal facet
配位环境|coordination environment
配位数|coordination number
分子动力学|molecular dynamics|MD
第一性原理分子动力学|ab initio molecular dynamics|AIMD
GROMACS模拟|GROMACS
LAMMPS模拟|LAMMPS
力场|force field
径向分布函数|radial distribution function|RDF
均方位移|mean square displacement|MSD
溶剂化鞘|solvation sheath|solvation shell
溶剂化结构|solvation structure
去溶剂化|desolvation
溶剂化|solvation
接触离子对|contact ion pair
溶剂分离离子对|solvent separated ion pair
离子聚集体|ionic aggregate
氢键|hydrogen bond
离子传输|ion transport|ionic transport
电子转移|electron transfer
电荷转移|charge transfer
固体电解质界面膜|solid electrolyte interphase|SEI
正极电解质界面膜|cathode electrolyte interphase|CEI
人工界面膜|artificial SEI
局部高浓度电解液|localized high concentration electrolyte|LHCE
高浓度电解液|high concentration electrolyte
水系电解液|aqueous electrolyte
醚类溶剂|ether solvent
氟化醚|fluorinated ether
碳酸酯|carbonate
电解液添加剂|electrolyte additive
离子液体|ionic liquid
锂盐|lithium salt
六氟磷酸锂|lithium hexafluorophosphate|LiPF6
氟化锂|lithium fluoride|LiF
硝酸锂|lithium nitrate|LiNO3
双三氟甲磺酰亚胺锂|LiTFSI
双氟磺酰亚胺锂|LiFSI
二甲氧基乙烷|dimethoxyethane|DME
二氧戊环|dioxolane|DOL
电解液|electrolyte
正极|cathode
负极|anode
隔膜|separator
集流体|current collector
粘结剂|binder
导电剂|conductive additive
电极|electrode
电池|battery
电化学|electrochemistry|electrochemical
储能|energy storage
电催化|electrocatalysis|electrocatalyst
催化剂|catalyst
催化|catalysis|catalytic
析氢反应|hydrogen evolution reaction
析氧反应|oxygen evolution reaction|OER
氧还原反应|oxygen reduction reaction|ORR
二氧化碳还原|carbon dioxide reduction|CO2 reduction
氧化还原动力学|redox kinetics
活性位点|active site
界面工程|interface engineering|interfacial engineering
异质结构|heterostructure
异质结|heterojunction
成核|nucleation
共嵌入|co intercalation
嵌入|intercalation
体积膨胀|volume expansion
水热合成|hydrothermal synthesis
静电纺丝|electrospinning|electrospun
原子层沉积|atomic layer deposition|ALD
化学气相沉积|chemical vapor deposition|CVD
高熵氧化物|high entropy oxide
过渡金属|transition metal
过渡金属氮化物|transition metal nitride
氮化钛|titanium nitride|TiN
二硫化钼|molybdenum disulfide|MoS2
五氧化二钒|vanadium pentoxide|V2O5
钙钛矿|perovskite
二维过渡金属碳氮化物|MXene
金属有机框架|metal organic framework|MOF
共价有机框架|covalent organic framework|COF
石墨烯|graphene
氧化石墨烯|graphene oxide
碳纳米管|carbon nanotube|CNT
碳纳米纤维|carbon nanofiber
氮掺杂碳|nitrogen doped carbon
多孔碳|porous carbon
活性炭|activated carbon
气凝胶|aerogel
二维材料|two dimensional material|2D material
纳米材料|nanomaterial
纳米片|nanosheet
纳米线|nanowire
纳米棒|nanorod
纳米颗粒|nanoparticle
纳米纤维|nanofiber
纳米管|nanotube
比表面积|specific surface area
孔隙率|porosity
介孔|mesoporous
微孔|micropore
聚合物|polymer
界面|interface
材料科学|materials science
材料|material
表征|characterization
人工智能|artificial intelligence|AI
机器学习|machine learning
深度学习|deep learning
大语言模型|large language model|LLM
语言模型|language model
生成式人工智能|generative AI
神经网络|neural network
图神经网络|graph neural network|GNN
卷积神经网络|convolutional neural network|CNN
强化学习|reinforcement learning
主动学习|active learning
迁移学习|transfer learning
贝叶斯优化|Bayesian optimization
高通量筛选|high throughput screening
材料信息学|materials informatics
原子间势|interatomic potential
机器学习势|machine learning potential
分子模拟|molecular simulation
自然语言处理|natural language processing|NLP
文献挖掘|literature mining
数据挖掘|data mining
科学文献|scientific literature
知识图谱|knowledge graph
文本挖掘|text mining
文献管理|reference management
数据可视化|data visualization
开源软件|open source software
文献管理工具|Zotero
科学计算|scientific computing
量子化学|quantum chemistry
量子计算|quantum computing
科研工作流|research workflow
自动化实验|automated experiment
"""
}
